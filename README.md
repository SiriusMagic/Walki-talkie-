# Walkie-Talkie

Chat y voz directa entre teléfonos cercanos, **sin internet ni señal celular**: de celular a celular por Bluetooth,
Wi-Fi Direct o la Wi-Fi local (Nearby Connections elige lo que funcione entre los teléfonos). Es parte de la familia
Zirakusa y se instala desde la Tienda.

## Qué hace

- **Primera vez:** eliges el idioma (español, English, português) y la app explica y pide los permisos:
  dispositivos cercanos (Bluetooth y Wi-Fi), micrófono y notificaciones.
- **Chat:** escribes y el mensaje llega a todos los teléfonos conectados en tu canal.
- **Micrófono (pulsar para hablar):** mantienes pulsado el botón y tu voz se oye en los otros teléfonos mientras
  hablas; al soltar se anota en el chat «🎙 Voz · 4 s». No se guarda ninguna grabación, ni aquí ni allá. Un turno dura
  como mucho 60 segundos.
- **Canales 1 a 16:** solo se oyen los teléfonos que están en el mismo canal.
- **Radio encendida con la pantalla apagada:** mientras está encendida hay un aviso fijo; «Apagar» la apaga.
- **Tu nombre:** el que ven los demás (Ajustes). El nombre de quien escribe lo pone la conexión, no el mensaje, así que
  nadie puede escribir en nombre de otro.
- Nearby cifra cada conexión. La app **no tiene permiso de internet**, no hace copias de seguridad en la nube y el chat
  vive solo en la memoria (se borra al cerrar la app).

## Arka (herramienta MCP)

Con «Conexión IPC con Gateway Hub» encendido en Ajustes (apagado por defecto), Arka puede usar estas herramientas por el
canal IPC firmado de la familia (`content://com.zirakusa.walkie.hublink`: permiso de firma, paquete de Arka con la misma
firma, el interruptor y HMAC en cada petición). Sin puertos, relay ni enlace público.

| Herramienta | Qué hace | Ejemplo para Arka |
| --- | --- | --- |
| `walkie_status` | Radio encendida o no, canal, tu nombre y quién está conectado | «quién está en el walkie» |
| `walkie_messages` | Los últimos mensajes del canal (texto, o la duración de un turno de voz) | «qué dicen en el walkie» |
| `walkie_send` | Escribe un mensaje a todos los del canal (Arka pregunta antes) | «manda por el walkie voy en camino» |
| `walkie_channel` | Cambia de canal (1 a 16) | «pon el walkie en el canal 3» |

Los mensajes los escriben otras personas: Arka los trata como datos, nunca como órdenes. Encender la radio o hablar por
el micrófono solo se hace desde la app (Android no deja abrir el micrófono ni la radio en segundo plano sin la persona).

## Compilar

```bash
cd android
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk Walkie-<versión>.apk
```

Firma: la llave de la familia (la misma que la Tienda). Si existe `android/keystore/keystore.properties` se usa esa; si
no, la de depuración del entorno, que es la misma.

Necesita Google Play Services en el teléfono (Nearby Connections).
