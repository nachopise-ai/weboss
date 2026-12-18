# WeBoss para Android

WeBoss es una aplicación de música para Android basada en [Metrolist](https://github.com/MetrolistGroup/Metrolist). Incluye perfiles de amigos, invitaciones por QR, sesiones de escucha y playlists compartidas.

## Descargar y actualizar

Descarga la APK firmada desde [Versiones de WeBoss](https://github.com/nachopise-ai/weboss/releases). Instala la 14.1.1 manualmente para activar los avisos de futuras versiones. WeBoss comprueba las nuevas publicaciones de este repositorio al abrir la app y verifica la firma y la huella SHA-256 antes de iniciar la instalación.

## Compilar

Usa JDK 21 y el SDK de Android indicado en `androidApp/build.gradle.kts`. Configura los identificadores de tu entorno según la [guía de Amigos](docs/friends.md). Para compilar Android ejecuta `gradlew.bat :androidApp:assembleRelease` en Windows o `./gradlew :androidApp:assembleRelease` en Linux y macOS.

Para publicar una actualización, incrementa la versión y el código de Android, firma el APK con la clave de la distribución y crea una publicación estable `vX.Y.Z` con el archivo `WeBoss-X.Y.Z.apk`.

## Licencia

El código de WeBoss se distribuye bajo [GNU GPLv3](LICENSE). Se conservan los avisos de derechos de autor y se reconoce el trabajo de [los colaboradores de Metrolist](https://github.com/MetrolistGroup/Metrolist/graphs/contributors).
