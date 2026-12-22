# DIARIO — OpenRadioFM

Qué se hizo cada día, lo más reciente arriba. Estado actual y pendientes: `HANDOFF.md`.

## 2026-12-22
- Modo online continuo (tarea 8), alphas 10 a 14. En el NWD aparecieron tres fallos: el icono de la nube no salía si la radio corregía la hora al arrancar, el seek y el volante no paraban el stream, y al volver a FM se cortaba la búsqueda. Corregidos y probados por Jaime en su NWD. Commit `6d94ba54`.
- 6.1 preparada (versionCode 92): licencia en «Acerca de», novedades y guía para usuario básico, README, web en 7 idiomas y mensaje de Telegram. 48 pruebas en PC. Publicada en GitHub y en la web con el OK de Jaime.
- APK de la 6.1 sustituida sin cambiar de versión: los testers pasan de «Acerca de» a «🙌 Agradecimientos» y en «Acerca de» quedan solo los desarrolladores.

## 2026-12-21
- K706 alpha4: la FM volvía a los 8 s de llamada. El equipo no cambia el modo de audio en llamadas BT y nuestra espera caducaba, así que le quitábamos el audio a la llamada.
- 6.0.1-alpha5 (versionCode 81): la FM espera a que Android devuelva el audio al colgar. 19 pruebas en PC.
- K706 alpha5 probada en coche por el tester: llamadas entrantes y salientes, descolgando y sin descolgar; la FM calla toda la llamada y vuelve al terminar. Commit `5e12a099` en `main` (alphas 2, 4 y 5).
- Menú de opciones nuevo fusionado con `main` en local (sin conflictos, sin push). APK 6.0.1-alpha6 (versionCode 83) con el menú y lo de K706 juntos; 19 pruebas en PC, sin probar en equipo.
- NWD: revisada la app original. Encontrado un fallo nuestro (el bit 0x08 es TP, no «RDS enganchado») que ocultaba el nombre y el RadioText en emisoras sin tráfico. Arreglado en la rama `nwd-rds-tp` (6.0.1-nwd-alpha1, versionCode 82, sin commit); 7 pruebas en PC con las tramas capturadas, pendiente de probar en el coche.
- NWD alpha1 probada en el coche: perfecto. Commit `5264da23` y fusión con `main`. Menú nuevo (alpha6) dado por bueno por Jaime.
- `main` subido a GitHub con K706, menú y NWD. APK conjunta 6.0.1-alpha7 (versionCode 84), 26 pruebas en PC, sin probar en equipo.
- Alpha7 instalada en el NWD: salía «Sin PTY» al arrancar. Corregido (`873e4772`) y añadido el modo noche con las luces del coche (`3e782e89`). 6.0.1-alpha9 (versionCode 86) probada en el coche: las dos cosas funcionan. Marcha atrás y freno de mano se dejan solo en el registro.
- MCU del NWD leído por ADB sin enviar nada: el registro del sistema muestra todas las tramas. Ideas nuevas: búsqueda por MCU y señales del coche. No hay nivel de señal ni PI.
- Segunda búsqueda en el NWD: el chip Si47925, que sí daría PI y señal, no está en este equipo (solo su controlador). Se deja el MCU. `main` subido con la alpha9; lo siguiente es el modo online continuo.

## 2026-12-20
- K706: resultados de la alpha2 del tester (@cborgon). Bien luces, freno de mano, BT, cortes, nombres y tildes; mal llamadas (la FM sonaba durante la llamada) y otra app de música (entraba la FM al colgar).
- Causa: el K706 no tiene SIM y la llamada va por BT, así que la app nunca la detectaba; además recuperaba el audio a los 150 ms y se peleaba con la app de llamadas.
- 6.0.1-alpha4 (versionCode 78, sin commit): llamadas por modo de audio, la FM no vuelve sola tras ceder el audio y espera creciente tras voz/llamada sin soltar el foco. 19 pruebas en PC; pendiente de probar en el coche.
- Descartado el arranque automático al encender (decisión de Jaime: la app se abre cuando la abre el usuario).
- Créditos de la 6.0.1: @cborgon y @Jose_Francisco (testers K706). Apuntadas para la próxima release: modo online continuo con el botón cloud, menú de opciones reorganizado (opción B) y limpieza de layouts.

- Menú de opciones reorganizado (tarea 9, opción B) en la rama `menu-opciones`, sin commit: menú principal corto, submenú «🎨 Apariencia» (con selector de diseño V2/V3/Sencillo) y diálogo «🌙 Modo noche». Fuera la sección de hardware, «Logos online» y el modo desarrollador; skins traducidas.
- Jaime, tras un vistazo rápido: vuelven los agradecimientos, ahora con los testers de la K706. APK `6.0.1-menu-alpha2` (versionCode 80) en `H:\`, sin probar en equipo y sin la alpha4 de K706.
- El modo online continuo (tarea 8) queda para otra sesión.
## 2026-12-19
- K706 alpha2: el usuario confirma luces automáticas y modo noche; falta el resto.
- MT8163 arrancaba siempre en 87.5: en modo directo el chip ya da 87500 y no se restauraba la emisora guardada. Arreglado en la 6.0.1-alpha3 sin bloquear emisoras reales en 87.6; probado en el coche y commit `7dc2558d` (solo MT8163; lo de K706 sigue sin commit).
- Inventario de material de los demás motores. Jaime consiguió `com.syu.ms` de FYT en claro: se puede usar sin permisos, pero en equipos con `radio_type` 4 seguramente depende de `com.syu.radio` (`INFORMES/FYT_COM_SYU_MS.md`).
- Borrados ~11 GB de firmwares duplicados o regenerables (7862 y 8667) y las APKs de prueba antiguas del 8667.

## 2026-12-17
- K706: a un usuario el modo noche por luces le iba al revés; la radio original lo lee al contrario que nosotros. Corregido en la 6.0.1-alpha1.
- Auditoría del motor K706 contra la radio original y registros reales de abril (`INFORMES/AUDITORIA_K706.md`): ya no depende de ella para sintonizar; fallos en llamadas, cierre, reconexión y datos del coche.
- 6.0.1-alpha2 con esos arreglos, guía de pruebas y mensaje para el usuario. Compila y pasan 7 pruebas en PC; sin probar en coche y sin commit.
- Decidido dejar fuera los cortes de audio por el foco hasta tener su registro, y los pasos de 50 kHz y la región.

## 2026-12-15 (tarde — publicación de la 6.0)
- alpha17 probada en el coche (NWD, launcher en blanco solucionado, MT8163 reprobado): commit `9c6e6141`, versión 6.0 (versionCode 74) `160e418e`.
- CHANGELOG, README y web de la 6.0 en 8 idiomas; Antigravity revisó las traducciones. Web con icono y estética Dial, favicon y dispositivos compatibles (`b4b987e6`).
- Release **6.0** publicada en GitHub con APK de 8,4 MB (misma firma que la 5.8). Decidido pasar a **GPL-3.0** desde la 6.0 y se recreó la release (`75230fdd`).
- Quitados los agradecimientos de la 5.8 de release, README, CHANGELOG y web (`ab461340`); en la app quedan para la próxima actualización.
- Revisión del repo público: sin claves ni datos sensibles; quitadas IPs y serie del HANDOFF y del README de magisk (`ef1d3fe5`). Pendiente la fuente Formula1 del editor web. Historial pesado (APKs antiguos): se deja como está.
- Respuesta preparada (ES/EN) a una issue sobre RDS en RK3326/RK01: cómo lo hacemos en HCN (`android.radio.RadioPlayer` y callback de `com.hcn.autoradio`), sin confirmar en ese hardware.
- Descartado cerrar la app y seguir la sospecha sobre NavRadio. Mensaje de Telegram para el grupo de Radios Android redactado.

## 2026-12-15 (mañana)
- NWD sin depender de la radio original: AutoScan, detección, FM/AM y teclas por el MCU (`a61e096f`).
- AutoScan en NWD: guarda por piloto estéreo y sigue en FM2 sin repetir (`422fbef2`). Probado: 21 emisoras, para en 108,0.
- Cuadro «Buscar stream» alineado (`9362a39d`); icono con el dial más grande y alpha15 (`8f1b4ffc`).
- Prueba con la radio original desactivada: la app va bien, pero tras reiniciar el launcher oficial quedó en blanco; reactivada
  la radio, sigue igual (causa sin confirmar). Jaime usa Agama. Decidido: no pedir a los usuarios que desactiven nada.
- Junsun V7 (MT8768): decidido dejarlo como en la 5.8, sin modo directo (alpha16, sin commit, sin probar en equipo).
- NWD: al apagar o quitar la app de recientes la radio se calla (alpha17, sin commit). Compila; sin probar en el coche. APK en `H:`.
- MTK8259_8667: decidido no tocarlo.

## 2026-12-14
- Auditoría del motor NWD (QS6 G5) contra el smali OEM (`INFORMES/AUDITORIA_NWD.md`): estéreo mal mandado, desmute que no sonaba, sintonía de arranque perdida, PS pegado, etc.; alpha10 con las mejoras.
- Probado en el coche por adb: una app de terceros puede registrarse en `com.nwd.kernel` y recibir las tramas del MCU (sonda alpha11).
- alpha12 (`23e66ea6`): NWD lee el estado directo del MCU, con el servicio OEM de respaldo. Fallo encontrado y corregido en el coche: el seek abría el buscador y se colaban nombres de la emisora anterior en memorias.
- TA desactivado en NWD (`545139f4`): barría el dial y abría la app OEM. alpha14 (`58dfe9a8`): recupera la fuente de audio al cerrar la app OEM con OpenRadioFM en pantalla.
- Validado en el coche: seek, nombres, llamada, marcha atrás y arranque en frío sin la app OEM.
- Rama `v6` pusheada a `origin/v6` (aún sin PR ni merge a `main`).
- **Tarde — revisión sin dispositivos** (2 exploradores, Cursor y Antigravity; `INFORMES/REVISION_MOTORES_Y_APK_2026-12-14.md`): fallos de motores, código muerto, partes comunes y peso del APK; contrastado con los firmwares de `02_DISPOSITIVOS` (SPD, Jancar, TS/MTK8259, FYT, K706).
- `13eed8cf`: APK 13,9 → 8,3 MB (fuera Compose, media3 dash/rtsp/okhttp y logo de 1 MB). Supabase: 0 streams DASH/RTSP entre 15.463. Probado en el NWD: FM y streaming.
- `71ee47ca`: SPD (mute mandaba CMD_RESET, AM ×100, bandas FM/AM, CMD_SET_FREQ), Jancar y FYT (no cerrarse al cambiar de layout, AM sin FmService). Sin probar en HU.
- `188bc2ec`: K706 (quitar el IMcuListener antes de re-registrar, banda por índice 0xA0 0x06, cierres con try). Sin probar en HU.
- `60282d7c`: NWD volante en segundo plano. El receptor de teclas no se registraba; las teclas 0x3E/0x3F también las atiende la radio OEM con `prefeb()` (saltaba a AM): corregimos a nuestra memoria a los 450 ms. Probado en el coche (6 pulsaciones OK; queda la etiqueta FM2).
- **Noche — limpieza del repo en GitHub** (`976da978` en `main`, con push): fuera 298 fuentes sin usar (~60 MB), imágenes del README a JPG, notas internas fuera de git (siguen en local), enlaces rotos; borradas las ramas `5.2.2`, `5.5-offline`, `5.2.0.MCU` y `K706_Root`. Fusionado en `v6` en local.
- Decidido: `v6` no se publica ni se sube hasta probarla en MT8163.
- **Última hora (sin commit):** MT8163 probado por Jaime, todo OK; quitado su aviso al volver de streaming a FM.
- Stream por emisora: botón STREAM en el diálogo de editar emisora, buscador de radio-browser (nombre/país/ciudad), guardado solo en local, ORIGINAL vuelve al de Supabase. Probado en el NWD tras arreglar el teclado que tapaba los campos.
- Volante NWD con la app delante: el NWD no pasa las teclas a la app (`enable_android_key = 0`); un primer arreglo que las ignoraba en primer plano se deshizo. Iba a nuestras memorias pero con etiqueta FM2: el MCU no permite elegir FM1 dentro de FM (smali OEM). Arreglo en `QS6Engine` (FM1 fijada por la app), sin probar.
- APK de prueba en H: `v6.0-alpha14-stream-volante-TEST.apk`; las demás de H borradas por Jaime.

## 2026-12-13
- **v6 (noche):** auditoría y descubrimiento en el HU de que el audio FM de MT8163 es un bucle `AudioRecord 1998 → AudioTrack`; con `FmRadioBinder` + `FmAudioBridge` OpenRadioFM suena sin la app OEM (alpha1–3 probadas en el coche por adb, mute OK).
- alpha4–9 en la rama `v6` (`d4533bae`…`ee3b2c19`, sin push): modo directo por defecto, fuga de repositorio, selector de motor, logo nuevo «Dial», notificación revisada, receptores protegidos y fallos de la revisión con Antigravity y Cursor CLI.
- alpha9 copiada a `H:\` para probar mañana en el coche; alpha4–9 sin probar en el HU.
- Ordenación del workspace `K706_RE` y de `OpenRadioFM` sin borrar nada: carpetas `01/02/03/99`, `_ARCHIVO/`, `_ASSETS/descompilados/` e `INDICE.md` en ambas raíces.
- Corregidas las rutas rotas por los movimientos (`debug_logs_*.bat`, HANDOFF, un comentario de código). Sin compilar ni probar los `.bat`.
- Commit `9dea3701` pusheado a `origin/main`; quedan sin tocar dos archivos de código modificados de antes.
- Detectados duplicados y dos archivos sensibles sueltos (`key_openradiofm`, `api supa.txt`); sin decidir qué hacer.

## 2026-11-19
- Publicada la release v5.8 (tag `ac0ca3ee`), naming NWD / MTK8259_8667 y agradecimientos (detalle en `HANDOFF.md` y `CHANGELOG.md`).
