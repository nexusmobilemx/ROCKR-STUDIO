# Motor de Rockr Studio web

`js/engine.js` es el mismo código que procesa las fotos en la app de Android, compilado de Java a JavaScript con [TeaVM](https://teavm.org) 0.14.1. Por eso la web y la app dan el mismo resultado.

- `src/main/java/com/rockrphoto/rockrstudio/core/`: copia del paquete `core` de la app de Android (Rockr Studio 2.8). Cambian dos cosas: `Pipeline.java` (en la web no hay hilos, así que `parallel()` corre todo en uno) y `Params.java`, que en la web no usa reflexión: copia y compara los ajustes con `ParamsAdj.java`, hecho a mano con la lista de campos.
- `src/main/java/com/rockrphoto/web/WebEngine.java`: lo que la página le pide al motor (abrir, ajustes, máscaras, IA, capas, lienzo 9:16, Ajustes por foto, vista previa, guardado por franjas y carrusel), como `Session.java` en Android.
- `src/main/java/com/rockrphoto/web/ParamsText.java`: pasa los ajustes entre la página y Java como texto `clave=valor;…`. Si `Params.java` gana un campo nuevo, se agrega aquí también.

Para volver a compilar: `./compilar.sh` (Java 17 o más nuevo y Maven).
Cuando cambie el motor de la app de Android, se copia otra vez `core/` (dejando `Pipeline.java`, `Params.java` y `ParamsAdj.java` de aquí; si `Params` gana un ajuste, se agrega a `ParamsAdj` y a `ParamsText`) y se compila.
