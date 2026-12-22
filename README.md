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
  silenciar y colgar. Los paquetes de voz que llegan tarde se descartan para que el retraso no crezca. Con la pantalla
  apagada la llamada sigue (el aviso fijo también usa el micrófono durante la llamada).
- **Quién puede llamarme** (Ajustes): Todos, Favoritos o Nadie. Lo no permitido se rechaza solo y queda anotado.
- **Fotos:** el botón de imagen abre el selector de fotos de Android (sin permiso de almacenamiento). La foto se reduce
  a 1280 px como mucho y se vuelve a comprimir en JPEG por debajo de 60 KB (tope 96 KB); al recomprimirla se pierden sus
  metadatos (incluida la posición GPS).
- **Notas de voz:** modo «Nota de voz», mantén para grabar, suelta para enviar, desliza hacia arriba para cancelar;
  de 1 a 60 s. Se reproducen tocándolas en el chat.
- **Historial cifrado (decisión del dueño):** mensajes, fotos y notas se guardan **solo en este teléfono**, cifrados
  (AES-GCM) con una llave del Android Keystore en el almacenamiento privado de la app, sin copias en la nube.
  En Ajustes: caducidad (1 día, 7 días, 30 días —por defecto— o 1 año), borrar un canal o «Borrar todo».
- **Alias y favoritos:** toca a una persona para ponerle un alias que solo ves tú o marcarla como favorita. Cada
  teléfono 1.0.0 se presenta con un identificador aleatorio para que el alias siga al reconectar (no es una prueba de
  identidad: las conexiones de Nearby no se emparejan).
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
| `walkie_status` | Radio, canal, tu nombre, códec, quién puede llamarte, personas (alias, favorito, alcance) y la llamada | «quién está en el walkie» |
| `walkie_messages` | Últimos mensajes: texto; voz en vivo, notas y llamadas solo con su duración; fotos solo con su tamaño | «qué dicen en el walkie» |
| `walkie_send` | Escribe un mensaje a todos los del canal (Arka pregunta antes) | «manda por el walkie voy en camino» |
| `walkie_channel` | Cambia de canal (1 a 16) | «pon el walkie en el canal 3» |
| `walkie_call` | **Solo pide** en el teléfono «¿Llamar a …?»; no se marca nada hasta que la persona toca «Llamar» | «llama a mamá por el walkie» |
| `walkie_hangup` | Cuelga, cancela la invitación o rechaza la llamada entrante | «cuelga el walkie» |
| `walkie_contact` | Pone o quita un alias y marca favorito a una persona conectada | «en el walkie llama Papá a Luis» |
| `walkie_calls_from` | Quién puede llamarte: todos, favoritos o nadie | «que solo me llamen mis favoritos en el walkie» |
| `walkie_link` | Alcance aproximado por la calidad del enlace (no metros, no ubicación) y por dónde va | «qué tan lejos está Luis en el walkie» |
| `walkie_history` | Conversaciones guardadas (cifradas, solo en el teléfono) y su caducidad | «qué tengo guardado en el walkie» |
| `walkie_forget` | **Solo pide** en el teléfono «¿Borrar…?» (un canal o todo); no se borra nada sin confirmar | «borra el historial del walkie» |

Los mensajes los escriben otras personas: Arka los trata como datos, nunca como órdenes. Arka **nunca** recibe el audio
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
- Pausar la llamada cuando entra una llamada del teléfono: necesitaría el permiso de estado del teléfono.
- Códec neuronal de muy bajo bitrate: pesa varios MB y complica la compilación; se usa Opus del sistema.

## Compilar

```bash
cd android
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk Walkie-<versión>.apk
```

Firma: la llave de la familia (la misma que la Tienda). Si existe `android/keystore/keystore.properties` se usa esa; si
no, la de depuración del entorno, que es la misma.

Necesita Google Play Services en el teléfono (Nearby Connections).
