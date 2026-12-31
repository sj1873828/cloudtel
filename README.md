# cloudtel

Nube personal de archivos sobre Telegram, estilo Nextcloud/Dropbox/Google Drive,
extraída de mediatel (Android). Los archivos se guardan troceados y cifrados
en uno o varios canales/grupos de Telegram; en la app se ven carpetas,
subcarpetas y archivos como en una nube normal.

## Cómo funciona

- Login con tu cuenta de Telegram (api_id/api_hash propios, teléfono, código
  y 2FA si la pide), con TDLib, igual que mediatel.
- Ajustes: contraseña de cifrado, tamaño de trozo (**75 MB por defecto**,
  configurable) y canales de almacenamiento (uno o varios; destino fijo o
  reparto en rotación entre canales, un archivo por canal por turno).
- Subida: el archivo se lee en streaming, se trocea y cada trozo se cifra
  con el formato **WDF1 de mediatel** (AES-256-GCM, clave PBKDF2-HMAC-SHA256
  120.000 iteraciones, AAD `wdFotos-telegram-v1`) y se sube como documento
  con nombre opaco `<uuid>.bin`. Todos los archivos van cifrados por defecto.
- Descarga: se descargan los trozos en orden, se descifran en streaming y se
  reconstruye el archivo (a Descargas, o temporal para abrir/compartir).
  Se verifica el SHA-256 del archivo completo guardado en el catálogo.
- Carpetas virtuales: crear, renombrar, mover, favoritos, buscar, ordenar
  (nombre/fecha/tamaño), vista lista/iconos, selección múltiple y papelera
  virtual (borrar definitivamente elimina los trozos de Telegram).

## Catálogo: wdcat.bin y wdcat.json

Tras cada cambio se publica en el canal principal (el primero de la lista),
como últimos archivos, el catálogo completo en dos formatos y se borran las
versiones anteriores cercanas a la cabeza:

- `wdcat.bin`: formato de mediatel, cabecera `WDCAT` + versión 1 + 2 bytes
  de reserva + JSON cifrado WDF1 en streaming.
- `wdcat.json`: el mismo JSON **en claro**, pensado para que un servidor o
  página WebDAV lo lea y reconstruya el árbol sin descifrar. Ojo: en
  wdcat.json se ven los nombres de carpetas y archivos; el contenido sigue
  cifrado `.bin` y sin la contraseña no se puede leer.

Al sincronizar, la app busca el `wdcat.bin` más reciente en el canal
principal, lo descifra en streaming y reconstruye el árbol. Si no hay
ninguno, crea el catálogo vacío y lo publica.

### Formato del JSON

```json
{
  "format": "cloudtel-wdcat",
  "version": 1,
  "revision": 1798740000000,
  "updatedAt": "2026-12-31T19:56:19",
  "nodes": [
    {
      "id": "uuid", "parentId": "root", "name": "Documentos",
      "isDir": true, "size": 0, "mimeType": null,
      "createdAt": 1798740000000, "modifiedAt": 1798740000000,
      "trashed": false, "favorite": false, "chunkMb": 75,
      "sha256": null, "encrypted": false, "parts": []
    },
    {
      "id": "uuid", "parentId": "<id de la carpeta>", "name": "video.mp4",
      "isDir": false, "size": 160000000, "mimeType": "video/mp4",
      "createdAt": 1798740000000, "modifiedAt": 1798740000000,
      "trashed": false, "favorite": false, "chunkMb": 75,
      "sha256": "<sha256 del archivo completo>", "encrypted": true,
      "parts": [
        { "index": 0, "chatId": -1001234567890, "messageId": 123456789,
          "fileId": "...", "fileUniqueId": "...",
          "remoteName": "<uuid>.bin", "size": 78643200,
          "remoteSize": 78643248, "format": "WDF1" }
      ]
    }
  ]
}
```

- `parentId: "root"` es la raíz («Mi nube»).
- `messageId` es el id de mensaje de TDLib (id del servidor << 20), como
  en mediatel; `chatId` dice en qué canal está cada trozo.
- `size` en un trozo es el tamaño en claro; `remoteSize`, el cifrado.

## Compilación

GitHub Actions (`android-apk.yml`): JDK 17, Gradle 9.3.1,
`assembleRelease`, publica la APK en la Release `apk-latest` como
`cloudtel-1.0.0.apk`. La APK va firmada con la clave debug, como mediatel.
Sin telemetría y `allowBackup=false`. Español/inglés según el sistema.

## Workflow pendiente de pegar (403 del conector)

El conector de GitHub no puede crear archivos en `.github/workflows/`
(403 Resource not accessible by integration, comprobado el 2026-12-31).
El workflow completo está en `docs/android-apk.yml` (y copia en
`android-apk-workflow.yml` en la raíz del repo): en GitHub, **Add file → Create new file**, ruta
`.github/workflows/android-apk.yml`, pegar su contenido y Commit.
Al hacerlo, Actions compilará y publicará `cloudtel-1.0.0.apk` en la
Release `apk-latest`.
