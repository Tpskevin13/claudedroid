package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: instala el sistema base y Claude Code en segundo plano e informa el avance
 * (0-100) a la pantalla de instalación. Es un singleton para que la instalación siga si la
 * pantalla se recrea (por ejemplo, al girar el teléfono).
 *
 * El porcentaje sale de:
 * <ul>
 *   <li>0-12: extracción del sistema base (real, por bytes del zip).</li>
 *   <li>12-100: los pasos que imprime el instalador ({@link #STEPS}). Entre un paso y otro la
 *   barra avanza despacio sin pasar al siguiente, así no parece trabada.</li>
 *   <li>Descarga de Claude Code: real, por el tamaño del archivo que se va descargando.</li>
 * </ul>
 */
final class ClaudedroidInstaller {

    interface Listener {
        void onProgress(int percent, String label);
        void onFinished(boolean success, @Nullable String errorDetail);
    }

    private static final String LOG_TAG = "ClaudedroidInstaller";

    private static final int BOOTSTRAP_END = 12;
    private static final int DOWNLOAD_START = 55;
    private static final int DOWNLOAD_END = 88;
    /** Tamaño aproximado del binario de Claude Code (el instalador dice ~233 MB). */
    private static final long DOWNLOAD_SIZE = 233L * 1024 * 1024;

    /** Texto que imprime el instalador → porcentaje al empezar ese paso y lo que se muestra. */
    private static final Object[][] STEPS = {
        {"[claudedroid] descargando el instalador", 12, "Preparando la instalación"},
        {"apt-get update", 14, "Actualizando paquetes"},
        {"apt-get full-upgrade", 18, "Actualizando paquetes"},
        {"installing base packages", 28, "Instalando herramientas básicas"},
        {"glibc-repo", 34, "Instalando componentes"},
        {"glibc-runner patchelf-glibc", 38, "Instalando componentes"},
        {"latest claude version", 50, "Buscando la última versión de Claude Code"},
        {"downloading", DOWNLOAD_START, "Descargando Claude Code"},
        {"verifying checksum", 89, "Verificando la descarga"},
        {"binary patched", 91, "Adaptando Claude Code a Android"},
        {"testing the new Claude Code", 92, "Probando Claude Code"},
        {"startup check passed", 96, "Terminando"},
        {"wrapper installed", 98, "Terminando"},
    };

    private static ClaudedroidInstaller sInstance;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Listener mListener;
    private boolean mRunning;

    // Solo se tocan en el hilo principal.
    private float mPercent;
    private int mStepFloor;
    private int mStepCeiling = BOOTSTRAP_END;
    private String mLabel = "Preparando el sistema";
    private boolean mDownloading;

    static synchronized ClaudedroidInstaller get() {
        if (sInstance == null) sInstance = new ClaudedroidInstaller();
        return sInstance;
    }

    /** Hay Claude Code instalado: la marca de esta app o el launcher del instalador (instalado por v0.2.0). */
    static boolean isInstalled() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/installed").exists()
            || new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "claude").exists();
    }

    static File getLogFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/install.log");
    }

    void setListener(@Nullable Listener listener) {
        mListener = listener;
        if (listener != null) listener.onProgress((int) mPercent, mLabel);
    }

    /** Empieza la instalación si no está corriendo. Llamar desde el hilo principal. */
    void start(Activity activity) {
        if (mRunning) return;
        mRunning = true;
        mPercent = 0;
        mDownloading = false;
        setStep(0, BOOTSTRAP_END, "Preparando el sistema");
        mHandler.post(mTicker);

        final Context appContext = activity.getApplicationContext();
        TermuxInstaller.sProgressListener = percent -> mHandler.post(() ->
            mPercent = Math.max(mPercent, percent * BOOTSTRAP_END / 100f));
        TermuxInstaller.setupBootstrapIfNeeded(activity, () -> {
            TermuxInstaller.sProgressListener = null;
            mPercent = Math.max(mPercent, BOOTSTRAP_END);
            new Thread(() -> runInstallScript(appContext), "claudedroid-install").start();
        });
    }

    private void setStep(int floor, int ceiling, String label) {
        mStepFloor = floor;
        mStepCeiling = ceiling;
        mLabel = label;
        mPercent = Math.max(mPercent, floor);
    }

    /** Cada medio segundo: avance lento dentro del paso, o avance real durante la descarga. */
    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            if (!mRunning) return;
            String label = mLabel;
            if (mDownloading) {
                long bytes = downloadedBytes();
                float fraction = Math.min(1f, bytes / (float) DOWNLOAD_SIZE);
                mPercent = Math.max(mPercent, DOWNLOAD_START + fraction * (DOWNLOAD_END - DOWNLOAD_START));
                label = String.format(java.util.Locale.ROOT, "%s · %d de %d MB", mLabel,
                    bytes / (1024 * 1024), DOWNLOAD_SIZE / (1024 * 1024));
            } else {
                float limit = mStepCeiling - 0.5f;
                if (mPercent < limit) mPercent += (limit - mPercent) * 0.015f;
            }
            if (mListener != null) mListener.onProgress((int) mPercent, label);
            mHandler.postDelayed(this, 500);
        }
    };

    /** Tamaño del binario que está bajando el instalador (versions/*.tmp). */
    private static long downloadedBytes() {
        File[] files = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude/versions").listFiles();
        long size = 0;
        if (files != null)
            for (File file : files)
                if (file.getName().endsWith(".tmp")) size = Math.max(size, file.length());
        return size;
    }

    private void onOutputLine(String line) {
        for (int i = 0; i < STEPS.length; i++) {
            if (!line.contains((String) STEPS[i][0])) continue;
            int floor = (int) STEPS[i][1];
            int ceiling = i + 1 < STEPS.length ? (int) STEPS[i + 1][1] : 100;
            String label = (String) STEPS[i][2];
            mHandler.post(() -> {
                mDownloading = floor == DOWNLOAD_START;
                setStep(floor, ceiling, label);
            });
            return;
        }
    }

    private void runInstallScript(Context context) {
        File logFile = getLogFile();
        //noinspection ResultOfMethodCallIgnored
        logFile.getParentFile().mkdirs();
        String lastLine = null;
        int exitCode;

        try (Writer log = new FileWriter(logFile, false)) {
            Process process = startProcess(context);
            process.getOutputStream().close();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", "");
                    log.write(line + "\n");
                    log.flush();
                    if (!line.trim().isEmpty()) lastLine = line.trim();
                    onOutputLine(line);
                }
            }
            exitCode = process.waitFor();
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Falló la instalación de Claude Code", e);
            exitCode = -1;
            lastLine = e.getMessage();
        }

        final boolean success = exitCode == 0 && isInstalled();
        final String detail = success ? null : lastLine;
        mHandler.post(() -> {
            mRunning = false;
            mDownloading = false;
            if (success) {
                mPercent = 100;
                mLabel = "¡Listo!";
                if (mListener != null) mListener.onProgress(100, mLabel);
            }
            if (mListener != null) mListener.onFinished(success, detail);
        });
    }

    /** Lanza "bash -l install-claude.sh" dentro de proot, con el entorno de una sesión de Termux. */
    private static Process startProcess(Context context) throws Exception {
        List<String> environment = new ArrayList<>();
        for (Map.Entry<String, String> entry : new TermuxShellEnvironment().getEnvironment(context, false).entrySet())
            environment.add(entry.getKey() + "=" + entry.getValue());
        environment.add("TERM=dumb");

        String bash = TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash";
        String[] arguments = {"bash", "-l", ClaudedroidSetup.getInstallScript().getAbsolutePath()};
        ClaudedroidProot.Command command = ClaudedroidProot.wrap(bash, TermuxConstants.TERMUX_HOME_DIR_PATH,
            arguments, environment.toArray(new String[0]));
        if (command == null) throw new IllegalStateException("proot no está disponible");

        List<String> commandLine = new ArrayList<>();
        commandLine.add(command.executable);
        commandLine.addAll(Arrays.asList(command.arguments).subList(1, command.arguments.length));

        ProcessBuilder builder = new ProcessBuilder(commandLine)
            .directory(new File(TermuxConstants.TERMUX_HOME_DIR_PATH))
            .redirectErrorStream(true);
        builder.environment().clear();
        for (String entry : command.environment) {
            int equals = entry.indexOf('=');
            if (equals > 0) builder.environment().put(entry.substring(0, equals), entry.substring(equals + 1));
        }
        return builder.start();
    }
}
