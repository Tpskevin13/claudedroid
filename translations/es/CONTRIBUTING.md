[English](../../CONTRIBUTING.md) · **Español** · [中文](../zh/CONTRIBUTING.md)

# Contribuir a Claudedroid

Gracias por ayudar. No hace falta escribir código: un reporte de error claro o una mejor traducción ayudan igual.

## Reportar un error o sugerir algo

Abrí un [issue](https://github.com/Tpskevin13/claudedroid/issues) y contá:

- qué hiciste, qué esperabas y qué pasó;
- tu celular, su versión de Android y la versión de Claudedroid;
- el informe de **Configuración → Diagnóstico** (leelo antes de publicarlo: sacá lo que no quieras que sea público).

Nunca publiques API keys, códigos de inicio de sesión ni los enlaces de "Usar desde la compu".

¿Encontraste un problema de seguridad? No abras un issue: seguí [SECURITY.md](SECURITY.md).

## Compilar

Necesitás:

- JDK 17 o posterior
- el SDK de Android con la API 36
- la versión del NDK que figura en `gradle.properties` (`ndkVersion`)

```bash
./gradlew assembleDebug
# APK en app/build/outputs/apk/debug/
```

Un APK de depuración está firmado con otra clave, así que Android no lo instala encima de la app publicada. Desinstalar la
publicada borra sus chats: antes hacé una copia de seguridad, o usá otro celular o un emulador.

[ARCHITECTURE.md](ARCHITECTURE.md) explica cómo funciona la app y qué hace cada clase. El código propio de Claudedroid está en las
clases que empiezan con `Claudedroid` (`app/src/main/java/com/termux/app/`); casi todo lo demás viene de Termux,
y conviene dejarlo como está, para poder seguir incorporando las actualizaciones de Termux.

## Probar

```bash
# Linux y macOS, solo una vez: los tests guardan archivos donde lo hace la app, y solo root puede crear /data
sudo install -d -o "$(id -un)" /data/data/com.claudedroid

./gradlew test
./gradlew :app:lintDebug
```

Ejecutá los tests en una computadora, **nunca dentro de Claudedroid en un celular**: escriben y borran archivos en la carpeta de la app,
así que borrarían tus propios chats y configuraciones.

Cada error que se arregla lleva un test que fallaba antes del arreglo, cuando se puede probar. GitHub ejecuta los mismos tests en
cada pull request.

## Escribir código

- Java 8 (la app funciona en Android 5 y posteriores: revisá el nivel de API de lo que uses).
- Mantenelo simple, sin bibliotecas nuevas salvo que no haya otra forma.
- Nada lento en el hilo principal: archivos, red y procesos van en un hilo aparte.
- Los comentarios dicen *por qué*, no qué hace la línea siguiente. Van en inglés, igual que los commits.
- Los textos de la pantalla van en los cuatro idiomas: `values/`, `values-es/`, `values-pt/` y `values-zh/claudedroid_strings.xml`.
  Los tests fallan cuando falta uno. Si no hablás alguno, decilo en el pull request y alguien lo revisará.
- Claudedroid pregunta antes de hacer algo en el celular o la cuenta del usuario. No agregues una forma de saltarse esa pregunta.

## Traducir

- **Mejorar un idioma:** editá su `claudedroid_strings.xml` y abrí un pull request.
- **Agregar uno:** el comentario al principio de `ClaudedroidLocale.java` enumera todos los lugares que hay que cambiar.
- **La página web** está en `docs/` (inglés), `docs/es/` (español), `docs/pt/` (portugués) y `docs/zh/` (chino). Los nombres de
  los botones tienen que ser los mismos que en la app.
- **Estos documentos** están en la raíz (inglés), `translations/es/` y `translations/zh/`. El README está también en
  portugués, francés, alemán y japonés (`pt/`, `fr/`, `de/`, `ja/`). Vale el original en inglés:
  si cambiás uno, cambiá también sus traducciones, o decí en el pull request que falta hacerlo.

## Mandar un pull request

1. Hacé un fork del repositorio y creá una rama desde `main`.
2. Un cambio por pull request: los chicos se revisan antes.
3. Contá qué cambia para la persona que usa la app y cómo lo probaste (celular y versión de Android). Agregá una captura
   si algo se ve distinto.
4. Si una clase es nueva o pasa a hacer otra cosa, actualizá [ARCHITECTURE.md](../../ARCHITECTURE.md).

Para algo grande, primero abrí un issue, así no trabajás en vano si no encaja.

Tu contribución se publica con la licencia del proyecto, GPLv3 (mirá [LICENSE.md](../../LICENSE.md), en inglés).
