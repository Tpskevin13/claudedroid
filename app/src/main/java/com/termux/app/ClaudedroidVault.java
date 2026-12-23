package com.termux.app;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Claudedroid: a copy closed with a password, so that nobody else can read it, not even the one
 * who keeps it. AES-256 in counter mode, then HMAC-SHA256 over the whole file; the keys come from
 * the password with PBKDF2 (HMAC-SHA256), done here because Android 5 to 7 do not have it.
 *
 * The file: "CDVAULT1", salt (16 bytes), rounds (4), check (16, to know if the password is right
 * without the rest), IV (16), the data, and its HMAC (32).
 */
final class ClaudedroidVault {

    private static final byte[] MAGIC = "CDVAULT1".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT = 16, CHECK = 16, IV = 16, MAC = 32;
    /** How much of the file is needed to check a password. */
    static final int HEADER = MAGIC.length + SALT + 4 + CHECK + IV;
    /** About a second on a phone: what each guess of the password costs. */
    private static final int ROUNDS = 300_000;
    private static final int MAX_ROUNDS = 10_000_000;

    private ClaudedroidVault() {}

    /** What the password becomes: with it the next copies are made without asking. */
    static final class Key {
        final byte[] salt;
        final int rounds;
        final byte[] master;

        Key(byte[] salt, int rounds, byte[] master) {
            this.salt = salt;
            this.rounds = rounds;
            this.master = master;
        }

        private SecretKeySpec sub(String use, String algorithm) throws GeneralSecurityException {
            return new SecretKeySpec(hmac(new SecretKeySpec(master, "HmacSHA256")).doFinal(use.getBytes(StandardCharsets.US_ASCII)), algorithm);
        }

        private byte[] check() throws GeneralSecurityException {
            return Arrays.copyOf(sub("check", "HmacSHA256").getEncoded(), CHECK);
        }
    }

    /** A new key from a password. Slow on purpose: not on the main thread. */
    static Key newKey(String password) throws GeneralSecurityException {
        return newKey(password, ROUNDS);
    }

    static Key newKey(String password, int rounds) throws GeneralSecurityException {
        byte[] salt = random(SALT);
        return new Key(salt, rounds, pbkdf2(password, salt, rounds));
    }

    /** Whether the file with this beginning is closed with a password. */
    static boolean isClosed(byte[] header) {
        return header.length >= HEADER && Arrays.equals(Arrays.copyOf(header, MAGIC.length), MAGIC);
    }

    /** The key of the file with this beginning, or null when the password is wrong. Slow too. */
    @Nullable
    static Key open(String password, byte[] header) throws GeneralSecurityException {
        ByteBuffer in = ByteBuffer.wrap(header, MAGIC.length, HEADER - MAGIC.length);
        byte[] salt = new byte[SALT];
        in.get(salt);
        int rounds = in.getInt();
        if (rounds < 1 || rounds > MAX_ROUNDS) throw new GeneralSecurityException("Bad file");
        Key key = new Key(salt, rounds, pbkdf2(password, salt, rounds));
        return fits(key, header) ? key : null;
    }

    /** Whether a key (kept from another copy) opens the file with this beginning. */
    static boolean fits(Key key, byte[] header) throws GeneralSecurityException {
        ByteBuffer in = ByteBuffer.wrap(header, MAGIC.length, HEADER - MAGIC.length);
        byte[] salt = new byte[SALT], check = new byte[CHECK];
        in.get(salt);
        int rounds = in.getInt();
        in.get(check);
        return Arrays.equals(salt, key.salt) && rounds == key.rounds && MessageDigest.isEqual(check, key.check());
    }

    /** What is written to the result goes closed to out. Closing it ends the file. */
    static OutputStream close(OutputStream out, Key key) throws IOException, GeneralSecurityException {
        byte[] iv = random(IV);
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key.sub("data", "AES"), new IvParameterSpec(iv));
        Mac mac = hmac(key.sub("mac", "HmacSHA256"));
        byte[] header = ByteBuffer.allocate(HEADER).put(MAGIC).put(key.salt).putInt(key.rounds).put(key.check()).put(iv).array();
        out.write(header);
        mac.update(header);
        return new FilterOutputStream(out) {
            private boolean mClosed;

            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] data, int offset, int length) throws IOException {
                byte[] closed = cipher.update(data, offset, length);
                if (closed == null) return;
                mac.update(closed);
                out.write(closed);
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                try {
                    byte[] last = cipher.doFinal();
                    if (last != null && last.length > 0) {
                        mac.update(last);
                        out.write(last);
                    }
                    out.write(mac.doFinal());
                } catch (GeneralSecurityException e) {
                    throw new IOException(e);
                } finally {
                    out.close();
                }
            }
        };
    }

    /** What is in a closed file. It is checked to the end first: nothing of a damaged one is used. */
    static InputStream open(File file, Key key) throws IOException, GeneralSecurityException {
        long data = file.length() - HEADER - MAC;
        if (data < 0) throw new IOException("Damaged copy");
        Mac mac = hmac(key.sub("mac", "HmacSHA256"));
        byte[] header = new byte[HEADER];
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 64 * 1024))) {
            in.readFully(header);
            mac.update(header);
            byte[] buffer = new byte[64 * 1024];
            for (long left = data; left > 0; ) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) throw new IOException("Damaged copy");
                mac.update(buffer, 0, read);
                left -= read;
            }
            byte[] end = new byte[MAC];
            in.readFully(end);
            if (!MessageDigest.isEqual(end, mac.doFinal())) throw new IOException("Damaged copy");
        }
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key.sub("data", "AES"), new IvParameterSpec(header, HEADER - IV, IV));
        InputStream in = new FileInputStream(file);
        for (long left = HEADER; left > 0; ) left -= in.skip(left);
        return new CipherInputStream(new Until(in, data), cipher);
    }

    /** The first bytes of a stream: the data, without the HMAC after it. */
    private static final class Until extends java.io.FilterInputStream {
        private long mLeft;

        Until(InputStream in, long length) {
            super(in);
            mLeft = length;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (mLeft <= 0) return -1;
            int read = in.read(buffer, offset, (int) Math.min(length, mLeft));
            if (read > 0) mLeft -= read;
            return read;
        }
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static Mac hmac(SecretKeySpec key) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        return mac;
    }

    /** RFC 8018, for one block: 32 bytes. */
    static byte[] pbkdf2(String password, byte[] salt, int rounds) throws GeneralSecurityException {
        // The same letters are the same password on any keyboard ("é" can be one character or two).
        byte[] bytes = Normalizer.normalize(password, Normalizer.Form.NFKC).getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) throw new GeneralSecurityException("No password");
        Mac mac = hmac(new SecretKeySpec(bytes, "HmacSHA256"));
        mac.update(salt);
        byte[] u = mac.doFinal(new byte[]{0, 0, 0, 1});
        byte[] key = u.clone();
        for (int i = 1; i < rounds; i++) {
            mac.update(u);
            mac.doFinal(u, 0);
            for (int j = 0; j < key.length; j++) key[j] ^= u[j];
        }
        return key;
    }
}
