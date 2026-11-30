# TicketVault

Aplicación Android privada para fotografiar, archivar, consultar, buscar y compartir tickets y facturas. Los documentos permanecen en el dispositivo.

## Funciones
- Captura de tickets con la cámara y almacenamiento privado.
- Registro de fecha y hora de captura.
- Ubicación GPS opcional, con permiso del usuario.
- Comercio, importe y notas editables.
- Listado con miniaturas y búsqueda por comercio, importe, notas y fecha.
- Visor a pantalla completa con ampliación y desplazamiento.
- Edición y eliminación con confirmación.
- Compartir tickets con fotografía y metadatos.
- Exportación de una copia ZIP con fotografías y datos CSV.
- Comprobación de versiones y actualización desde GitHub Releases.

## Privacidad y copias de seguridad
Los tickets se guardan localmente y no se sincronizan con la nube. La desinstalación elimina los datos privados de la aplicación. Exporta periódicamente una copia ZIP y guárdala fuera del teléfono si quieres conservar tus tickets.

## Requisitos
- Android 8.0 (API 26) o posterior.

## Descargar
Versión estable: **1.3.2**. [Descargar desde GitHub Releases](https://github.com/rubenseglop/TicketVault/releases).

## Actualizaciones
TicketVault consulta GitHub Releases al abrirse. Si encuentra una versión posterior, muestra las opciones para actualizar o hacerlo más tarde. La APK se descarga y Android abre su instalador; la confirmación final corresponde al usuario.

Los cambios en main activan GitHub Actions, que compila, firma y publica la APK en una Release. Incrementa versionCode y versionName en app/build.gradle.kts al preparar una versión nueva.

## Firma de publicación
TicketVault utiliza el certificado maestro común a las nueve aplicaciones Android. La firma debe mantenerse estable para permitir actualizaciones sin desinstalar. La clave privada se conserva fuera del repositorio y se entrega al workflow mediante SIGNING_KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS y KEY_PASSWORD. Nunca subas el keystore ni sus contraseñas a Git.

## Compilar
Con JDK 17, Android SDK y Gradle:

~~~bash
gradle :app:assembleDebug
~~~

APK de depuración: app/build/outputs/apk/debug/app-debug.apk.

## Licencia

Este proyecto se distribuye bajo la **Apache License 2.0**. Consulta el archivo [LICENSE](LICENSE) para ver el texto completo.

Copyright 2026 rubenseglop.
