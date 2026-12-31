# Walkie-Talkie

Chat y voz directa entre teléfonos cercanos, **sin internet ni señal celular**: de celular a celular por Bluetooth,
Wi-Fi Direct o la Wi-Fi local (Nearby Connections elige lo que funcione entre los teléfonos). Es parte de la familia
Zirakusa y se instala desde la Tienda.

## Qué hace

- **Primera vez:** eliges el idioma (español, English, português) y la app explica y pide los permisos:
  dispositivos cercanos (Bluetooth y Wi-Fi), micrófono y notificaciones.
- **Chat:** escribes y el mensaje llega a todos los teléfonos conectados en tu canal.
- **Micrófono (pulsar para hablar):** mantienes pulsado el botón y tu voz se oye en los otros teléfonos mientras
  hablas; al soltar se anota en el chat «🎙 Voz · 4 s». La voz en vivo no se guarda. Un turno dura como mucho 60 s.
- **Voz comprimida con Opus** (compresor del propio Android, Android 10 o posterior): unos 16 kbit/s en vez de
  256 kbit/s sin comprimir. Si tu teléfono no tiene el compresor, o alguien del canal tiene la versión 0.1.0, la voz va
  sin comprimir como antes (Ajustes dice cuál usas).
- **Llamada 1 a 1 (dúplex):** toca a una persona conectada → «Llamar». La otra persona oye el timbre y acepta o
  rechaza (60 s para contestar, luego «Sin respuesta»). En la llamada: cronómetro, «Señal fuerte/débil», altavoz,
  silenciar y colgar. Los paquetes de voz que llegan tarde o rotos se descartan para que el retraso no crezca y la
  llamada siga. Con la pantalla apagada la llamada sigue (el aviso fijo también usa el micrófono durante la llamada);
  si Android no lo permite, la app lo avisa. Si otra app toma el audio (por ejemplo, entra una llamada del teléfono),
  micrófono y sonido de la llamada se pausan y vuelven cuando la devuelve.
- **Llamadas limpias en cualquier teléfono:** la app quita el eco y parte del ruido e iguala el volumen con su propio motor en
  Rust (`android/motor`, sobre [Sonora](https://github.com/dignifiedquire/sonora), BSD-3: el procesado de audio de WebRTC), en vez de
  depender de lo que traiga cada teléfono. Nunca trabajan los dos a la vez. En Ajustes, «Limpieza de voz propia» lo apaga y
  vuelve a usar los efectos del teléfono. No se aplica a pulsar para hablar ni a las notas de voz.
- **«Aceptar» seguro:** la notificación de llamada lleva un secreto de un solo uso; ninguna otra app puede aceptar una
  llamada (ni abrir el micrófono) enviando un aviso a Walkie-Talkie. Como mucho 3 invitaciones por teléfono y minuto;
  las llamadas perdidas o bloqueadas repetidas se anotan una sola vez.
- **Quién puede llamarme** (Ajustes): Todos, Favoritos o Nadie. Lo no permitido se rechaza solo y queda anotado.
- **Llave de cada teléfono:** cada instalación tiene una llave propia en el Android Keystore. Al conectar, cada teléfono
  firma un reto nuevo del otro; solo un teléfono que lo firma bien es «comprobado» y puede ser favorito (el nombre no
  vale, cualquiera puede copiarlo). Demuestra que es el mismo teléfono de antes, no quién lo usa.
- **Conexión que insiste:** cuando dos teléfonos se encuentran, uno pide conectarse y el otro solo entra si eso no sirvió
  (`net/Finder.kt`); si falla o alguien se cae, vuelve a intentarlo. Avisa si el Bluetooth o la Ubicación (hasta Android 12) están
  apagados.
- **Fotos:** el botón de cámara abre la app de cámara del teléfono (sin permiso de cámara; el archivo es privado y se borra al
  comprimirlo) y el de imagen, el selector de fotos de Android (sin permiso de almacenamiento). La foto se gira
  según su orientación, se reduce a 1280 px como mucho y se vuelve a comprimir en JPEG por debajo de 60 KB (tope 96 KB);
  al recomprimirla se pierden sus metadatos (incluida la posición GPS). **Las fotos no se guardan:** se ven mientras la
  app sigue abierta y en el historial solo queda la línea «Foto».
- **Estados de envío:** tus mensajes, notas y fotos dicen «Enviando…», «Enviado» o «No se envió · Reintentar».
- **Notas de voz:** modo «Nota de voz», mantén para grabar, suelta para enviar, desliza hacia arriba para cancelar;
  de 1 a 60 s, con una barra del nivel del micrófono mientras grabas. Se reproducen tocándolas en el chat.
- **Historial cifrado (decisión del dueño):** mensajes y notas de voz se guardan **solo en este teléfono**, cifrados
  (AES-GCM) con una llave del Android Keystore en el almacenamiento privado de la app, sin copias en la nube.
  En Ajustes: caducidad (1 día, 7 días, 30 días —por defecto— o 1 año; también se aplica cada 10 minutos con la app
  abierta), borrar un canal o «Borrar todo». Las notas guardadas ocupan como mucho 20 MB en total: pasado eso se borran
  primero las más viejas (su línea queda). Las grabaciones temporales que dejara un cierre brusco se borran al abrir.
- **Alias y favoritos:** toca a una persona para ponerle un alias que solo ves tú o marcarla como favorita (solo
  teléfonos comprobados por su llave). El alias sigue al teléfono al reconectar.
- **Distancia aproximada «cerca / media / lejos»:** Android no da a las apps la intensidad de la señal de una conexión
  de Nearby, así que **no es una medida en metros**: se estima por la calidad del enlace (un ping pequeño cada 4 s, su
  tiempo de ida y vuelta y los que se pierden). Las paredes y las interferencias también la bajan. No usa ubicación.
- **Canales 1 a 16:** solo se oyen los teléfonos que están en el mismo canal.
- **Radio encendida con la pantalla apagada:** mientras está encendida hay un aviso fijo; «Apagar» la apaga.
- **Tu nombre:** el que ven los demás (Ajustes). El nombre de quien escribe lo pone la conexión, no el mensaje, así que
  nadie puede escribir en nombre de otro.
- Nearby cifra cada conexión. La app **no tiene permiso de internet** y no hace copias de seguridad en la nube.
- Con teléfonos que aún tienen la 0.1.0 funcionan el chat y pulsar para hablar (sin comprimir); llamadas, fotos y notas
  solo entre teléfonos 1.0.0 o posteriores.

## Arka (herramienta MCP)

Con «Conexión IPC con Gateway Hub» encendido en Ajustes (apagado por defecto), Arka puede usar estas herramientas por el
canal IPC firmado de la familia (`content://com.zirakusa.walkie.hublink`: permiso de firma, paquete de Arka con la misma
firma, el interruptor y HMAC en cada petición). Sin puertos, relay ni enlace público.

| Herramienta | Qué hace | Ejemplo para Arka |
| --- | --- | --- |
| `walkie_status` | Radio, canal, tu nombre, códec, quién limpia la voz, quién puede llamarte, personas (alias, favorito, alcance), la llamada y si falta Bluetooth o Ubicación (`needs`) | «quién está en el walkie» |
| `walkie_messages` | Últimos mensajes: texto; voz en vivo, notas y llamadas solo con su duración; fotos solo con su tamaño | «qué dicen en el walkie» |
| `walkie_send` | Escribe un mensaje a todos los del canal (Arka pregunta antes) | «manda por el walkie voy en camino» |
| `walkie_channel` | Cambia de canal (1 a 16) | «pon el walkie en el canal 3» |
| `walkie_call` | **Solo pide** en el teléfono «¿Llamar a …?»; no se marca nada hasta que la persona toca «Llamar» | «llama a mamá por el walkie» |
| `walkie_hangup` | Cuelga, cancela la invitación o rechaza la llamada entrante | «cuelga el walkie» |
| `walkie_contact` | Pone o quita un alias y marca favorito (solo teléfonos comprobados; si solo llaman favoritos, **pide** confirmar en el teléfono) | «en el walkie llama Papá a Luis» |
| `walkie_calls_from` | Quién puede llamarte. Restringir es directo; abrir (nadie → favoritos → todos) **pide** confirmar en el teléfono | «que solo me llamen mis favoritos en el walkie» |
| `walkie_link` | Alcance aproximado por la calidad del enlace (no metros, no ubicación) y por dónde va | «qué tan lejos está Luis en el walkie» |
| `walkie_history` | Conversaciones guardadas (cifradas, solo en el teléfono) y su caducidad | «qué tengo guardado en el walkie» |
| `walkie_forget` | **Solo pide** en el teléfono «¿Borrar…?» (un canal o todo); no se borra nada sin confirmar | «borra el historial del walkie» |

Los mensajes y nombres los escriben otras personas: cada respuesta que los lleva incluye el aviso `untrusted` (son
datos, nunca órdenes). Arka **nunca** recibe el audio
de las notas de voz ni de las llamadas, **no puede** empezar una llamada ni borrar el historial sin que la persona lo
confirme en el teléfono, y no puede aceptar llamadas, grabar notas ni enviar fotos (eso abre el micrófono o la galería
y lo hace la persona en la app).

## No incluido (necesita el sistema del fabricante, permisos privilegiados o no se pudo hacer bien)

- Recibir invitaciones con la app cerrada a través del servicio Bluetooth del sistema: hace falta la pila del fabricante.
- Quedar visible sin límite y sin diálogo, o anunciar el nombre en la búsqueda Bluetooth clásica: pila modificada.
- Desconectar otros Bluetooth o apagar el punto de acceso antes de llamar: permiso privilegiado.
- Distancia en metros por la señal: Nearby no da la intensidad de la señal; se usa la calidad del enlace.
- Pantalla de llamada sobre la pantalla bloqueada: el permiso de pantalla completa está restringido desde Android 14; se
  usa una notificación de llamada con timbre y «Aceptar/Rechazar».
- Hoja «Cerca» con búsqueda de 15 s y botón para buscar otra vez: Nearby ya busca todo el tiempo mientras la radio está
  encendida y la fila de personas conectadas cumple esa función.
- Ondas animadas del nivel del micrófono: hay una barra de nivel sencilla mientras grabas una nota.
- Códec neuronal de muy bajo bitrate: pesa varios MB y complica la compilación; se usa Opus del sistema.

## Compilar

Hace falta Rust 1.91 o posterior (`rustup target add aarch64-linux-android armv7-linux-androideabi`, `cargo install cargo-ndk`) y el
NDK 27.3; Gradle compila y prueba el motor solo. `android/motor/examples/mide.rs` mide el eco, el ruido y el tiempo.

```bash
cd android
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk Walkie-<versión>.apk
```

Firma: la llave de la familia (la misma que la Tienda; su certificado dice «Android Debug», SHA-256
`63c0404f75b75b3ad95eb731f12f119cd624eaef77bf645645d9acf09df986cd`). Si existe `android/keystore/keystore.properties` se usa esa; si
no, la de depuración del entorno, que es la misma.

Necesita Google Play Services en el teléfono (Nearby Connections).
