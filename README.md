# TicketVault

Aplicación Android para fotografiar, organizar, geolocalizar y compartir tickets y facturas.

## Primera versión
- Captura desde la cámara del teléfono.
- Fotografías almacenadas en el directorio privado de la aplicación (no se guardan en DCIM ni en la galería).
- Fecha y hora de captura.
- Coordenadas GPS opcionales, con permiso del usuario.
- Nombre del establecimiento editable.
- Búsqueda por establecimiento y ubicación.
- Compartir el ticket mediante el menú de Android.

Los datos se guardan localmente en el dispositivo. No hay sincronización en la nube.

## Compilar
Abrir el proyecto con Android Studio (JDK 17, Android SDK 35) o ejecutar:

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Firma y actualizaciones
TicketVault tendrá un certificado de firma propio, independiente de cualquier otra aplicación. No se debe reutilizar el keystore de conSaldoApp ni de ToolboxApp.

La publicación firmada se habilitará mediante GitHub Actions y GitHub Secrets. Nunca subas el keystore ni sus contraseñas al repositorio.
