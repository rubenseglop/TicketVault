# TicketVault

Aplicación Android privada para fotografiar, archivar, buscar, consultar y compartir tickets y facturas.

## Funciones
- Captura desde la cámara del teléfono.
- Fotografías almacenadas exclusivamente en el directorio privado de la aplicación (no se guardan en DCIM, Galería ni Google Fotos).
- Fecha y hora registradas al iniciar la captura.
- Coordenadas GPS opcionales, con permiso del usuario.
- Nombre del establecimiento, importe y notas editables.
- Listado con miniaturas y búsqueda por comercio, importe, notas y fecha.
- Visor a pantalla completa con ampliación por pellizco y desplazamiento.
- Edición y eliminación de tickets con confirmación.
- Compartir un ticket con su fotografía y metadatos.
- Exportar una copia ZIP con las fotografías y un CSV de los datos.
- Comprobación de versiones en GitHub Releases y descarga/instalación desde la aplicación.

Los datos permanecen localmente en el dispositivo. No hay sincronización en la nube.

## Compilar
JDK 17 y Android SDK 35:

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Firma y actualizaciones
TicketVault debe mantener siempre el mismo certificado de firma para que Android permita actualizarla sin desinstalarla ni perder los tickets. El certificado será exclusivo de TicketVault; no se debe reutilizar el de conSaldoApp ni el de ToolboxApp.

La publicación firmada usa estos GitHub Actions Secrets:
- `SIGNING_KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

Nunca se debe subir el keystore ni sus contraseñas al repositorio. Antes de publicar la primera Release firmada hay que resolver la continuidad de firma con la APK de prueba ya instalada en los dispositivos.


## Release 1.3.1

Incluye comprobación automática de nuevas versiones al abrir TicketVault. La instalación siempre requiere confirmación del usuario en Android.


La aplicación comprueba las nuevas versiones al abrirse y permite descargar la APK desde GitHub. La instalación requiere confirmación del usuario.


El aviso de actualización ofrece las acciones «Actualizar» y «Más tarde»; no instala APK sin confirmación.
