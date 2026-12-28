# Rockr Studio web · by @rockrphoto

Editor de fotos cinemático para fotos de concierto, en el navegador. Es la versión web de la app de Android y usa el mismo motor, así que una foto sale igual en las dos.

**Abrir:** https://nexusmobilemx.github.io/ROCKR-STUDIO/

Funciona en iPhone (Safari), Android (Chrome) y PC (Chrome, Edge, Safari). Tu foto se edita en tu propio equipo: no se sube a ningún lado.

## Instalar como app
- **iPhone:** abre el enlace en Safari → botón Compartir → *Agregar a pantalla de inicio*.
- **Android:** en Chrome, menú ⋮ → *Instalar app* (o *Agregar a pantalla principal*).
- **PC:** en Chrome o Edge, el ícono de instalar en la barra de direcciones.

Después de abrirla una vez funciona sin internet. La IA para seleccionar al músico (6 MB) se baja la primera vez que la usas.

## Qué tiene
- **Editar foto:** Looks (con intensidad; Naranja oscuro con tono y amplitud) y *↺ Edición anterior*; Luz con AUTO; Color; Efectos (claridad, nitidez, enfoque de paso alto, ruido, viñeta con sus puntos sobre la foto, mate, grano, texturas y barras de cine); Recorte (8 proporciones, vertical u horizontal, enderezar, 90°); Sujeto (toca al músico y la IA lo recorta; pincel, suavizar, borde, sujeto y fondo por separado); Capas (arriba de la columna, ver abajo); FX (glow, halación, destellos, destello anamórfico, movimiento, RGB, fugas de luz, neblina, cada uno con "Sujeto sin FX").
- **Deslizando sobre la foto**, como en la app: ↕ eliges el ajuste y ↔ cambias su valor. En PC funciona igual con el mouse; la rueda acerca y la barra espaciadora muestra la original.
- **Comparar** antes/después, mantener presionado para ver la original, deshacer y rehacer (Ctrl+Z / Ctrl+Y), guardar (Ctrl+S).
- **Guardar copia:** JPG a tamaño original (hasta 16 MP, el límite del navegador en iPhone), calidad 95, con los datos de la cámara. Se comparte directo (en iPhone: Compartir → Guardar imagen) o se descarga.
- **Carrusel 3:4 para Instagram:** lienzo continuo de 1 a 20 slides de 1080 × 1440; Una por slide, Panorama o En blanco; mover, escalar y girar con imán; zonas *Ocupa 1 · 2 · 3 · Libre*; Llenar, Encajar, Recortar, Fusión con pincel, Capas, candado, Duplicar; Look, Ajustes por foto o de todo el carrusel, Fondo y FX en todo el lienzo; Vista IG; guarda todos los slides en orden. El carrusel queda guardado en el navegador para retomarlo.
- **Capas:** la base y hasta 4 fotos encima (doble exposición), cada una con su fusión, opacidad, posición, tamaño y giro (arrastra, usa las esquinas o dos dedos), pincel para borrar o recuperar partes y "Dentro del sujeto"; ↓ ↑ cambian su orden.
- **Ajustes por foto** (en Capas): encendido, Looks, Luz, Color, Efectos, Sujeto y FX ajustan solo la foto elegida (la base o una de encima, cada una con su propio sujeto); apagado, ajustan todas. Los ajustes que hiciste con el botón apagado siguen sobre todo.
- **Lienzo 9:16:** con el recorte 9:16 vertical, la foto se vuelve un lienzo de 1080 × 1920 con fondo negro: la base y cada capa se mueven y cambian de tamaño libres, sin depender del recorte (en Capas, la base tiene Llenar, Ajustar y Girar 90°). Se ven las guías de la zona segura de Reels de Instagram en todas las herramientas; no salen en la foto guardada. El lienzo se guarda a 2160 × 3840.

## Archivos
- `index.html`, `css/`, `js/`: la página. `js/engine.js` es el motor compilado; `js/worker.js` lo corre aparte para que la pantalla no se trabe.
- `model/magic.rseg`: la IA para seleccionar al músico.
- `java/`: el código del motor y cómo compilarlo (ver `java/LEEME.md`).
