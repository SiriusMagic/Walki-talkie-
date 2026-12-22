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
