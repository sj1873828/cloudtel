# cloudtel

Nube personal de archivos sobre Telegram, estilo Nextcloud/Dropbox/Google Drive,
extraída de mediatel (Android). Los archivos se guardan troceados y cifrados
en uno o varios canales, grupos o contactos de Telegram; en la app se ven carpetas,
subcarpetas y archivos como en una nube normal.

## Cómo funciona

- Login con tu cuenta de Telegram (api_id/api_hash propios, teléfono, código
  y 2FA si la pide), con TDLib, igual que mediatel.
- Ajustes: contraseña de cifrado, **segunda contraseña opcional**
  (doble cifrado, ver abajo), tamaño de trozo (**75 MB por defecto**,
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
- Importación de copia corregida (1.0.12): importar
  `.cloudtel`, `.mediatel` o `.wdfotos` ya no se queda en
  «Importando». El histórico de la copia se salta en streaming
  sin cargarlo en memoria (antes se cargaba entero y podía
  colgar o cerrar la app), se validan antes canales, teléfono,
  contraseñas, api_id/api_hash y sesión, se aplican los
  canales guardados de las tres apps (incluidos canal destino
  y almacenamientos Telegram de wdFotos) y se verifica
  releyendo lo guardado; el resumen dice qué quedó importado.
  La lectura del wdcat va con tiempo límite de 75 s: si tarda,
  la configuración queda importada y se avisa para sincronizar,
  sin bloquear. Contraseña incorrecta o archivo no reconocido:
  error claro y no se toca nada. Abajo en Ajustes se muestra
  la versión real del paquete instalado (versionName y
  versionCode del APK), nunca un texto fijo.
- Copiar y sincronizar carpetas (1.0.11): en el almacenamiento
  interno, el menú ⋮ de un directorio ofrece **«Copiar a la nube
  de Telegram»**, eligiendo la carpeta de destino en la nube y
  copiando todo con la misma estructura de carpetas,
  subcarpetas y archivos (lo ya igual se salta y lo cambiado se
  sustituye). También **sincronización bidireccional**: una o
  varias carpetas de Telegram se vinculan a una carpeta del
  móvil (desde el ⋮ de la carpeta local o de la de la nube) y
  la propia carpeta muestra el icono redondo de sincronizar;
  los cambios locales suben a la nube, los de la nube bajan al
  móvil, los borrados se propagan (en la nube van a la
  papelera) y si un archivo cambió en ambos lados se conserva
  la versión perdedora como «(conflicto fecha)». El estado de
  la última sincronización se guarda en el dispositivo y el
  wdcat se relee antes y se republica después de cada
  operación.
- Opciones Fossify en el menú ⋮ (1.0.10): Mostrar/No mostrar
  ocultos, Recuento de columnas con check de 1 a 15 (o automático
  con pellizco), tema oscuro, formato de fecha (15.02.2023,
  15/02/2023, 15 febrero 2023… y formato 24 horas), Administrar
  favoritos (carpetas de la nube y del dispositivo), Administrar
  pestañas mostradas (Archivos / Archivos recientes / Análisis de
  almacenamiento), tirar desde arriba para refrescar y mantener la
  última fecha de modificación en las operaciones (renombrar,
  mover, favorito, papelera, subir y descargar). En el desplegable
  de almacenamiento aparece también el **almacenamiento interno
  del dispositivo** (permiso de acceso a todos los archivos):
  navegar carpetas con miniaturas, abrir, compartir, subir a la
  nube cifrado, favorito, renombrar, nueva carpeta y borrar.
- Miniaturas y reproductor (1.0.9): preview en lista y
  cuadrícula para imágenes, vídeos (fotograma) y audio con
  portada, guardada en la ficha del wdcat al subir y generada
  para archivos antiguos descifrando el primer trozo con caché
  local. Vídeo a pantalla completa sin barras; audio primero
  en mini reproductor encima de las pestañas inferiores
  (portada pequeña, atrás, pausa, adelante) y al tocar la
  portada se abre grande con portada, barra de progreso,
  anterior/siguiente y ±10 s. Pellizcar o alejar dos dedos
  hace los iconos/miniaturas más grandes o más pequeños, y el
  tamaño se recuerda. Icono de sincronizar redondo azul con
  flechas circulares blancas.
- Tema y opciones tipo Fossify File Manager (1.0.8): fondo claro,
  buscador redondeado azul claro con ordenar/favoritos/⋮, ruta en píldora,
  carpetas azules, vista Cuadrícula/Lista y diálogo «Ordenar por»
  (Nombre/Tamaño/Modificación/Extensión, Ascendente/Descendente,
  «Ordenar partes numéricas por su valor»), ambos con «Solo para esta
  carpeta», lista con «N elementos», botón ＋ flotante azul
  (Subir/Escanear/Nueva carpeta/Sincronizar) y barra inferior
  Archivos/Recientes/Almacenamiento. Se conservan «Nube», el icono
  redondo de sincronización ⟳, Escanear, el reproductor y el doble
  cifrado.
- Icono redondo de sincronización en Inicio y Archivos (1.0.7): al tocarlo
  relee el wdcat más reciente del canal y sobrescribe el catálogo local,
  mostrando los últimos archivos subidos o modificados en otro dispositivo.
  Cabecera de estado con altura fija para que la interfaz no salte.
- Título «Nube» arriba a la izquierda en Inicio (1.0.6): al tocarlo muestra
  el nombre del canal y al tocarlo otra vez vuelve a «Nube».
- Ojo 👁 en todos los campos de contraseña para verla al hacer clic (1.0.6).
- Reproductor propio de audio y vídeo dentro de la app (1.0.6): clic en un
  archivo de audio o vídeo lo reproduce directamente, descifrando trozo a
  trozo (WDF1, WDFD con dos contraseñas, WDF2 o claro), sin descargar el
  archivo entero primero.
- Botón **Escanear** junto a Subir (1.0.6): foto con la cámara para escanear
  documentos, guardada cifrada en la carpeta actual de la nube.
- **Sincronizar todo y reescribir cifrado** en Ajustes (1.0.6): resincroniza
  todo el contenido; lo no cifrado se cifra y, si se puso una segunda
  contraseña nueva o se cambió alguna, se reescribe todo con las nuevas
  contraseñas, guardando cada archivo en el wdcat al terminar.

## Catálogo: wdcat.bin y wdcat.json

Tras cada cambio se publica en el canal principal (el primero de la lista),
como últimos archivos, el catálogo completo en dos formatos y se borran las
versiones anteriores cercanas a la cabeza:

- `wdcat.bin`: formato de mediatel, cabecera `WDCAT` + versión 1 + 2 bytes
  de reserva + JSON cifrado WDF1 en streaming.
- `wdcat.json`: el mismo JSON, pero **también cifrado** igual que
  `wdcat.bin` (cabecera `WDCAT` + versión 1 + 2 bytes de reserva + JSON
  cifrado WDF1 en streaming, con la contraseña de cifrado). En el chat de
  Telegram ninguno de los dos se puede leer: ni la estructura ni los
  nombres de carpetas y archivos. Solo queda visible el nombre del
  archivo (`wdcat.json` / `wdcat.bin`), sin caption ni títulos en claro.

Un servidor o página WebDAV que quiera usar `wdcat.json` necesita la
contraseña de cifrado: salta la cabecera de 8 bytes `WDCAT\x01\x00\x00` y
descifra el resto como WDF1 (AES-256-GCM, clave PBKDF2-HMAC-SHA256 con
120.000 iteraciones, sal de 16 bytes y nonce de 12 tras la marca `WDF1`,
AAD `wdFotos-telegram-v1`); el resultado es el JSON de abajo.

Al sincronizar —y automáticamente al abrir la app y tras importar
una copia— la app busca el wdcat más reciente (`wdcat.bin` o
`wdcat.json`) en el canal principal, lo descifra en streaming y
reconstruye el árbol. **El wdcat es la fuente de verdad completa**
(1.0.5): dentro del JSON cifrado va también `config` con los
canales de almacenamiento, canal principal y destino, tamaño de
trozo y rotación, además de carpetas y archivos con sus trozos.
Cada cambio republica el wdcat, así otro dispositivo lo lee primero
y sabe la estructura completa de la nube. Las contraseñas no van
en el wdcat.

## Doble cifrado opcional (1.0.5)

En Ajustes, **segunda contraseña** opcional. Si están las dos,
los archivos nuevos se cifran dos veces: marca `WDFD` + WDF1
exterior con la segunda contraseña envolviendo un WDF1 interior
con la primera (AES-256-GCM y PBKDF2 en cada capa, sales y nonces
distintos); el wdcat se publica como `WDCAT` versión 2 con la
misma doble capa. Sin segunda contraseña todo sigue en WDF1
normal, compatible con mediatel, y los archivos antiguos de una
sola capa se siguen leyendo aunque luego se ponga la segunda.
En otro dispositivo hacen falta las dos contraseñas para lo
doblemente cifrado; la copia exportada las lleva dentro. Compatibilidad hacia atrás: un `wdcat.json` antiguo
en claro se sigue leyendo, y al publicar se sustituye por la versión
cifrada borrando las anteriores cercanas a la cabeza. Si no hay ninguno,
crea el catálogo vacío y lo publica cifrado.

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

## Copia cifrada: exportar / importar (como mediatel)

En Ajustes, **Exportar copia** e **Importar copia**, igual que mediatel:

- Exportar pide contraseña (vacía = la contraseña de cifrado), deja
  elegir los canales a incluir y guarda directamente en el
  almacenamiento interno, **Descargas/cloudtel.cloudtel**, sin
  selector del sistema. Al terminar verifica la copia descifrándola
  y dice cuántos canales, carpetas y archivos lleva.
- Importar elige el archivo, pide su contraseña, valida primero
  (si la contraseña no es, no se toca nada) y restaura solo
  configuración, canales, contraseñas y sesión. **No toma el
  historial de la copia importada** (1.0.5): después lee el wdcat
  del canal principal y reconstruye desde ahí carpetas, archivos
  y configuración. Si el canal no tiene wdcat, lo crea vacío; si
  no descifra, avisa y no usa el historial de la copia.
  **Acepta copias `.cloudtel`, `.mediatel` y `.wdfotos`** con la
  misma contraseña (1.0.12: importación en streaming sin
  cargar el histórico, canales/teléfono/contraseñas/sesión
  verificados tras aplicar y wdcat con tiempo límite).
- Formato: mismo contenedor que mediatel, zip cifrado entero con
  **WDF1** (AES-256-GCM, PBKDF2 120.000) en streaming, con
  `meta.json` (ajustes, canales y secretos, con
  `mediatel_channels` y claves wdFotos), `cloudtel_catalog.json`
  (estructura de carpetas/archivos, mismo JSON del wdcat),
  `wdfotos_telegram.json` (histórico en formato mediatel/wdfotos
  generado desde el catálogo) y `tdlib/**` (sesión).
- Compatibilidad 100 % con mediatel/wdfotos al importar: todos
  los canales de la copia pasan a almacenamientos de cloudtel y
  cada uno aparece además como carpeta con sus archivos
  (título, tamaño, fecha, trozos con chat/mensaje, cifrado
  WDF1/WDF2 o claro, contraseña por canal y portada), descargables
  desde cloudtel. Lo que no tiene equivalente (listas, favoritos
  multimedia, etiquetas, posición, grupo/portada manual…) se
  conserva íntegro en el campo `extra` de cada archivo y en las
  claves originales, para reexportar sin perderlo. Fusión sin
  duplicar por id y por canal+mensaje, gana el más reciente.
- Al exportar, la copia cloudtel también se importa en
  mediatel/wdfotos: lleva `mediatel_channels`, histórico
  `wdfotos_telegram.json` y sesión. Límite real de vuelta: en
  mediatel no existe el árbol de carpetas cloudtel, así que allí
  los archivos se ven por canal (la carpeta de origen viaja en
  `cloudtelParentId` y al reimportar en cloudtel se recupera);
  carpetas vacías y papelera no se representan en mediatel.
- El tamaño de trozo de mediatel se conserva en las claves
  originales; cloudtel mantiene el suyo (75 MB por defecto).
- Almacenamiento múltiple: en Ajustes se eligen varios canales,
  grupos o contactos a la vez, con buscador/filtro, primeros 50
  y «Más canales, contactos y grupos…» para ver hasta 2000; cada
  uno muestra su tipo, y principal/destino/rotación funcionan
  entre todos.

## Compilación

GitHub Actions (`android-apk.yml`): JDK 17, Gradle 9.3.1,
`assembleRelease`, publica la APK en la Release `apk-latest` como
`cloudtel-<versión>.apk`. La APK va firmada con la clave debug, como mediatel.
Sin telemetría y `allowBackup=false`. Español/inglés según el sistema.

## Workflow

`.github/workflows/android-apk.yml` ya está creado en el repo
(2026-12-31): cada push a `main` compila y publica la APK en la
Release `apk-latest`. Copia de referencia en `docs/android-apk.yml`.

Autor: Ángel
