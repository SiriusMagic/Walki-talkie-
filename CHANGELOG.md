# Walkie-Talkie 1.2.0: se conecta mejor, y fotos con la cámara

> **No probado en teléfonos reales.** La conexión se comprobó en el ordenador, con teléfonos simulados que se encuentran a la vez.

- **Arreglado: los teléfonos no se conectaban bien, sobre todo en el canal 1.** El canal 1 no tenía nada especial: es el de fábrica y
  donde está casi todo el mundo. Al encontrarse, los dos teléfonos pedían conectarse a la vez, los pedidos chocaban y la app no volvía a
  intentarlo. Ahora uno pide primero, el otro solo entra si eso no sirvió, y se insiste hasta lograrlo.
- **Vuelve a conectarse sola** si alguien se cae pero sigue cerca. Si no aparece nadie en un minuto, empieza la búsqueda de nuevo.
- Si la radio no arranca (por ejemplo, con el Bluetooth apagado), lo intenta otra vez cada 8 segundos.
- **Avisa si falta algo:** Bluetooth apagado o, hasta Android 12, Ubicación apagada. Antes solo decía «Buscando teléfonos…».
- Al cambiar de canal ya no se cuela un teléfono del canal anterior, y tocar el canal en el que ya estás no desconecta a nadie.
- **Foto con la cámara:** un botón nuevo junto al de la galería. Usa la cámara del teléfono, así que no pide permiso de cámara. La foto
  no se guarda: se borra en cuanto sale comprimida. Si algo falla a medias, se borra la próxima vez que se abra la app.
- **Arka:** `walkie_status` dice con `needs` si falta Bluetooth o Ubicación. No hay herramienta para hacer o enviar fotos: la cámara solo
  la abres tú.

**Medido en el ordenador** (300 repeticiones; todos se encuentran a la vez y cada conexión tarda 1 s): con nombres distintos, 2 teléfonos
quedan conectados en 1,7 s y 5 en 4,8 s. Con el mismo nombre decide el azar: lo normal es 6 s para 2 y 12 s para 5, y lo peor, 42 s. Por eso
conviene poner un nombre distinto en cada teléfono (Ajustes).

# Walkie-Talkie 1.1.0: llamadas sin eco, con motor en Rust

> **No probado en un teléfono real.** Medido en el ordenador, con voces de verdad y un altavoz, un cuarto y una red simulados.

- **La app limpia la voz de las llamadas:** quita el eco y parte del ruido e iguala el volumen, igual en todos los teléfonos. Antes
  dependía de lo que trajera cada uno, y algunos no traen nada.
- **«Limpieza de voz propia»** (Ajustes, encendida): apágala si tu teléfono suena mejor solo. Vale desde la próxima llamada. Nunca
  trabajan a la vez la app y los efectos del teléfono.
- Si el micrófono pierde un trozo, el motor se da cuenta y vuelve a quitar el eco.
- **Licencias** en Ajustes.
- **Arka:** `walkie_status` dice quién limpia la voz (`voiceCleaning`). Sin herramienta para cambiarlo: es una preferencia de oído, y se
  decide escuchando la llamada.

**Medido en el ordenador**
- Eco de 40 a 400 ms: pasado el arranque, baja entre 54 y 79 dB. En el primer segundo baja menos: de 5 a 38 dB.
- Una voz baja (-42 dB) sale a -24 dB; una normal (-22 dB) se queda igual. El ruido constante solo baja 4 dB.
- Cuando los dos hablan a la vez, la voz de cerca pierde algo mientras quita el eco.
- Tarda 0,07 ms por cada 10 ms de llamada y usa unos 4 MB de memoria mientras dura.

Pulsar para hablar y las notas de voz siguen igual. El APK crece porque lleva el motor para dos tipos de procesador. Sin permisos nuevos y
compatible con la 1.0.0: cada teléfono limpia lo suyo. Misma firma: se actualiza encima.

# Walkie-Talkie 1.0.0: llamadas, voz comprimida, fotos, notas de voz e historial cifrado

- **Voz comprimida con Opus** (Android 10 o posterior): unas 16 veces menos datos; si no se puede, sin comprimir.
- **Llamada 1 a 1 dúplex** con timbre, aceptar/rechazar, 60 s para contestar, cronómetro, señal fuerte/débil,
  altavoz, silenciar y colgar. **Quién puede llamarme**: todos, favoritos o nadie.
- **Fotos** giradas según su orientación y comprimidas (menos de 60 KB, sin metadatos), que **no se guardan** (solo se
  ven con la app abierta), y **notas de voz** de 1 a 60 s con barra de nivel.
- **Estados de envío** «Enviando… / Enviado / No se envió · Reintentar».
- **Historial** de mensajes y notas guardado solo en el teléfono, cifrado con una llave del sistema, con caducidad
  (también con la app abierta), borrar por canal y «Borrar todo» (decisión del dueño); notas hasta 20 MB en total.
- **Seguridad:** solo la notificación de la app puede aceptar una llamada (secreto de un solo uso); llave propia por
  teléfono para comprobar favoritos; límite de invitaciones; la llamada se pausa si otra app toma el audio.
- **Alias y favoritos** por persona, y **distancia aproximada** «cerca / media / lejos» por la calidad del enlace
  (no son metros).
- **Arka**: nuevas herramientas `walkie_call`, `walkie_hangup`, `walkie_contact`, `walkie_calls_from`, `walkie_link`,
  `walkie_history` y `walkie_forget`; `walkie_status` y `walkie_messages` muestran más. Llamar, borrar, abrir «quién
  puede llamarme» y añadir favoritos cuando solo llaman favoritos solo se piden: la persona confirma en el teléfono.
  Arka nunca recibe audio y cada respuesta con palabras de otros lleva el aviso `untrusted`.
- Nuevo permiso: micrófono en segundo plano **solo durante una llamada** (`FOREGROUND_SERVICE_MICROPHONE`).
- Misma firma que 0.1.0: se actualiza encima, sin desinstalar.
- No probado aún entre dos teléfonos reales.

# Walkie-Talkie 0.1.0: chat y voz entre teléfonos cercanos sin internet

- **Elige tu idioma** al abrir por primera vez: español, English o português (se cambia en Ajustes).
- **Permisos explicados** antes de pedirlos: dispositivos cercanos, micrófono y notificaciones.
- **Chat del canal** por Bluetooth, Wi-Fi Direct o Wi-Fi local, sin internet ni señal.
- **Pulsar para hablar**: tu voz se oye en los otros teléfonos mientras mantienes el botón; no se guarda.
- **Canales 1 a 16** y radio encendida con la pantalla apagada.
- **Arka**: herramientas `walkie_status`, `walkie_messages`, `walkie_send` y `walkie_channel` por el canal IPC firmado
  (apagado hasta que lo enciendas en Ajustes).
