# HANDOFF — OpenRadioFM (único handoff activo)

_Última sesión: 2026-12-22 — **6.1 publicada (versionCode 92)**: https://github.com/kapi21/OpenRadioFM/releases/tag/v6.1: modo online continuo hecho y probado en el NWD por Jaime (`6d94ba54`), fusionado en `main` y subido._

_Anterior: 2026-12-21 — K706 **alpha5 probada en coche: llamadas resueltas**, commit `5e12a099`; **menú nuevo fusionado en `main`** y APK **alpha6** (menú + K706) **OK según Jaime**; NWD **nwd-alpha1 probada en coche** (`5264da23`) y también fusionada. **alpha9 probada en el NWD: género al arrancar y modo noche con las luces.** Antes, 2026-12-20 (tarde): **menú de opciones nuevo (tarea 9)** en la rama `menu-opciones`: submenús Apariencia y Modo noche, agradecimientos de vuelta con los testers K706; APK `6.0.1-menu-alpha2` en `H:\` sin probar._

## Próxima sesión
1. **Abrir la 6.1 en un equipo** (la APK publicada no se ha abierto en ninguno; es la alpha14 probada más una línea en «Acerca de») y probar la actualización 6.0 → 6.1 conservando memorias.
2. **Telegram:** lo manda Jaime; texto en `_RELEASES/MENSAJE_TELEGRAM_6.1.md`.
3. **Recoger opiniones del modo online en K706 y MT8163** (sin probar ahí) y de una llamada en K706 con la 6.1.
4. Pendientes menores: `RootRDSSource` usa la hora del sistema (mismo fallo de reloj corregido en el icono de la nube); limpieza de layouts (tarea 10); cadenas STREAM/buscador solo en es/en; OK por escrito del colaborador del V7 a la GPL-3.0; en la web, algunos títulos muestran las vocales con tilde en otra letra (la tipografía no las trae).
5. **MCU del NWD, agotado (21-dic):** no manda PI ni nivel de señal; el controlador Si47925 cargado es para otros modelos (DSP 8/9/17; el de Jaime es 4). Detalle en `INFORMES/PRUEBA_KERNEL_NWD.md` (local, fuera de git).

## Hecho reciente (2026-12-22 — modo online continuo y release 6.1)
- **Release 6.1:** https://github.com/kapi21/OpenRadioFM/releases/tag/v6.1 (tag `v6.1` en `fac63f27`, Latest; la APK sale de un commit posterior de `main`). APK `_RELEASES/OpenRadioFM.v6.1.apk`: versionCode 92, 8,4 MB, MD5 `8FDA32F8…`, SHA-256 `f8b9dc75…` (sustituida el mismo 22-dic; la primera, `503ABC06…`, tuvo 4 descargas y solo difiere en los textos de abajo), misma firma que la 6.0, 48 pruebas en PC OK. Copiada a `H:\`. Web al día en 7 idiomas.
- **Modo online (tarea 8, `6d94ba54`):** `OnlineModeState`, `StreamRetryPolicy`, `StreamingUiCoordinator`. Probado por Jaime en el NWD (alpha14). El icono solo sale con internet y «Modo Fuera de Línea» desactivado.
  - Reglas: cambiar de memoria sigue online; seek, paso manual, cambio de banda o memoria sin stream vuelven a FM; sin internet espera en silencio y reintenta; no se recuerda al reabrir.
  - El aviso de sesión cambia `mLastFreq` antes que el motor, por eso se decide en `EngineCallbackCoordinator`.
  - Se vuelve a FM con la frecuencia quieta 500 ms (máx. 10 s): K706 y MT8163 no avisan de que están buscando.
  - El icono y el modo noche usan `SystemClock.elapsedRealtime()`: la hora de la radio salta al arrancar.
- **«Acerca de»:** línea con GPL-3.0 y el enlace al código. Solo desarrolladores (Jimmy80, Csaba, Alessandro). En «🙌 Agradecimientos»: grupo de Telegram, @cborgon, @Jose_Francisco, Luis @luisfandi y Al @a87lv.

## Hecho reciente (2026-12-21 — NWD: nombre y RadioText en emisoras sin TP; rama `nwd-rds-tp`)
- **Rama `nwd-rds-tp`** (commit `5264da23`), **fusionada con `main` el 21-dic sin conflictos** (`4fa13caf`).
- **Fallo:** el bit `0x08` de la máscara RDS es **TP**, no «RDS enganchado» (`RDSType` de la OEM). Las emisoras sin TP no mostraban PS ni RT (CAD-100 en 89.1, `INFORMES/kprobe_nwd_2026-12-14.log`).
- **Arreglo:** `NwdRdsGate` (clase pura) acepta PS/RT tras el reinicio de RDS (trama 03 con PS a ceros), con TP, si el PS cambia o tras 1,5 s sin reinicio (arranque); descarta el PS repetido de la emisora anterior. `isTpEnabled()` ya es real y se apaga al cambiar de emisora.
- **APK:** `_RELEASES/OpenRadioFM - v6.0.1-nwd-alpha1-TEST.apk` (versionCode 82, MD5 `95FBC27A…`, misma firma; copiada a `H:\`). 7 pruebas nuevas con las secuencias capturadas. **Probada en el NWD por Jaime (21-dic): perfecto.** Por ADB, el MCU mandó nombre nuevo en 10 de 13 sintonías, 9 en menos de 1,5 s.
- **Probar:** 89.1 (CAD-100) muestra nombre y TP apagado; 90.1, 87.6 y 96.9 con TP encendido; saltar entre memorias, seek y arranque sin que se vea el nombre de la emisora anterior; AutoScan guarda los nombres bien.
- **Ideas NWD sin hacer:** silencio corto (`com.nwd.ACTION_REQUEST_SHORT_MUTE`), `com.nwd.action.ACTION_SET_MUTE`, aviso FM/AM al DSP `ak7604` (`noticeOsFmBand`), límites de banda por dt 0x0A, sensibilidad (tipo 0x7B, ajuste de fábrica: con cuidado).

## Hecho reciente (2026-12-21 — K706: resultado de la alpha4 y 6.0.1-alpha5)
- **Alpha4 en coche:** la FM se corta al sonar la llamada, pero vuelve a los 8 s con la llamada en curso (`..\radio_activity_20261221_125148.log`).
- **Causa:** en una llamada BT el K706 deja `getMode()` en 0 (el vigilante `K706CallModeTracker` no detecta nada) y `K706VoiceHoldPolicy` caducaba a los 8 s: pedíamos el foco y se lo quitábamos a la llamada. La única vez que se esperó bastante (12:52:45) llegó GAIN solo a las 12:53:00.
- **Arreglo (commit `5e12a099`, con alpha2+alpha4):** la espera ya no caduca; acaba con GAIN, foco concedido o Play. Fuera los strikes.
- **APK:** `_RELEASES/OpenRadioFM - v6.0.1-alpha5-k706-TEST.apk` (versionCode 81, MD5 `C0F48F27…`), copia y `PRUEBAS_alpha5.txt` en `..\02_DISPOSITIVOS\K706_test\`. 19 pruebas en PC OK.
- **Probada en coche (tester, 21-dic, `..\radio_activity_20261221_145119.log`):** llamadas entrantes y salientes, descolgando y sin descolgar; la FM calla toda la llamada y vuelve al terminar. 4 cortes de 17, 22, 61 y 17 s, todos acabados con GAIN.
- **Detalle menor sin tocar:** en el segundo corte (14:51:55) el TICK siguió con `radio=true` aunque el canal era el 4; quizá el botón o la notificación marquen «sonando» durante la llamada.
- **Por vigilar:** si alguna app de voz (AA/Zlink) no suelta el foco, la FM quedaría callada hasta Play o reabrir la app. Volver a la app durante una llamada (`onResume` → `switchToFmAudio`) aún relanza la FM: no visto en el registro, sin tocar.

## Hecho reciente (2026-12-20 — menú de opciones nuevo, tarea 9; rama `menu-opciones`)
- **Rama `menu-opciones`** en el worktree `..\OpenRadioFM-menu` (commit `454c202f`), **fusionada con `main` el 21-dic sin conflictos**. APK conjunta: `_RELEASES/OpenRadioFM - v6.0.1-alpha6-menu-k706-TEST.apk` (versionCode 83, MD5 `5E646D3B…`, misma firma), 19 pruebas en PC OK, **OK según Jaime (21-dic)**.
- Menú principal corto + submenú **🎨 Apariencia** (diseño de pantalla V2/V3/Sencillo con `MainActivity.setLayoutMode()`, tema, tipografía, fondo, iconos, números, relieve HD, logo superior, Modo noche, lado de presets solo V2, ocultar controles solo V3) + diálogo **🌙 Modo noche** (automático, horario, logos nocturnos). Quitados: sección «Automatización por hardware», `switchLogosOnline` (`RadioRepository` pide logos si no está offline), fila y diálogo de agradecimientos, `pref_dev_mode_enabled`. Skins y aviso de ingeniería traducidos; 23 cadenas nuevas en los 13 idiomas.
- **Comprobado tras fusionar:** `K706EngineeringDialog` y `MainActivity` usan las mismas claves `pref_hw_*` (luces, marcha atrás, freno de mano). Las APK menu-alpha1/2 no lo llevan: sustituidas por la alpha6.
- **APK:** `_RELEASES/OpenRadioFM - v6.0.1-menu-alpha1-TEST.apk` (versionCode 79 solo en el APK, MD5 `A0E249C2…`, misma firma; copiada a `H:\`). **No lleva la alpha4 de K706**: solo para probar el menú en MT8163/NWD. `assembleRelease` + tests OK.
- **Jaime (20-dic, tras un vistazo rápido): vuelven los agradecimientos** (cambia la decisión de quitarlos de la app en la 6.0.1): fila «Agradecimientos» bajo «Acerca de» y `dialog_acknowledgements.xml` restaurados, con línea nueva `ack_testers_k706` («Pruebas en K706: @cborgon y @Jose_Francisco», 13 idiomas). **APK:** `_RELEASES/OpenRadioFM - v6.0.1-menu-alpha2-TEST.apk` (versionCode 80, MD5 `E135870E…`, misma firma). Copiada a `H:\`.

## Hecho anterior (2026-12-20 — K706: resultados de la alpha2 y 6.0.1-alpha4)
- **Prueba en coche (tester @cborgon):** `..\PRUEBAS_alpha2 resultados.txt` + `..\radio_activity_20261220_092934.log`. Bien: luces, freno de mano (eléctrico), BT, cortes, nombres tras Power, tildes. Mal: 3 marcha atrás (su pantalla con CANBUS ni activa la cámara: aparcado), 4 **FM sonando durante la llamada**, 5 con otra app de música **entra la FM** al colgar, 10 no arranca sola al encender (**no es fallo: decisión de Jaime, la app se abre cuando la abre el usuario; no hacer autoarranque**).
- **Causas (log):** el K706 no tiene SIM → la llamada va por BT y `TelephonyManager` siempre IDLE (ni una línea `K706_CALL`; la llamada sale como `LOSS_T VOICE_SESSION_AA_OR_TTS`). Tras cada `-2` el heartbeat recuperaba el foco a los 150 ms y relanzaba la FM; la app de llamadas lo quitaba a los ~4 s → ping-pong, y en los huecos sonaba la FM. Tras `LOSS` permanente `mUserWantsFmAudio` seguía true y el heartbeat metía la FM en cuanto `isMusicActive()` caía un instante.
- **Arreglos (en `main`, commit `5e12a099`):** (1) `K706CallModeTracker` + vigilante del modo de audio cada 500 ms (RINGTONE/IN_CALL/IN_COMMUNICATION) y rama `CALL_AUDIO_MODE` en LOSS_T; listener refactorizado en `onCallStarted/onCallEnded(origen)`. (2) `mFmYieldedToOtherApp`: tras `LOSS` la FM no vuelve sola (heartbeat, NAV, restauración al colgar) hasta Play/GAIN; al colgar solo se restaura si no hay otra música. (3) `K706VoiceHoldPolicy`: en LOSS_T de voz/llamada **no se abandona el foco** (para recibir GAIN al colgar) y el heartbeat espera 8 s; si la otra app lo vuelve a quitar <6 s tras recuperarlo, la espera sube a 30/60/120 s. TICK con `yielded=` y `hold=`.
- **APK:** `_RELEASES/OpenRadioFM - v6.0.1-alpha4-k706-TEST.apk` (versionCode 78, MD5 `E589891A…`, misma firma), copia y guía `PRUEBAS_alpha4.txt` en `..\02_DISPOSITIVOS\K706_test\`. 19 pruebas en PC OK. **Nada probado en un K706.**
- **Resuelto con el log de la alpha4 (21-dic):** el modo de audio **no** cambia en llamadas BT; GAIN sí llega al colgar si no se le quita el foco a la llamada.

## Hecho reciente (2026-12-19 — FYT: servicio `com.syu.ms` y limpieza de firmwares)
- **Material por motor (sin K706/NWD/MT8163):** SPD ya es directo al MCU (códigos corregidos, sin probar); MTK8259_8667 y Jancar hablan con servicios del sistema (no dependen de la app OEM); FYT depende de la app OEM por intents; V7 sin firmware; 7862 sin motor.
- **FYT:** Jaime consiguió `190000000_com.syu.ms.apk` (v2.23.0718.1700, **en claro**) → `..\02_DISPOSITIVOS\FYT Teyes\`, decompilada en `jadx_com.syu.ms\`. Detalle en `INFORMES/FYT_COM_SYU_MS.md`.
  - Bind sin permisos ni comprobación de llamante: acción `com.syu.ms.toolkit` → `IRemoteToolkit.getRemoteModule(1)` (radio) → `IRemoteModule.cmd(id, int[], float[], String[])` / `register(IModuleCallback, code, 1)`. Cmd: 3/4 paso, 5/6 seek, 11 banda, 13 freq (centésimas de MHz), 25 powerOn, 32 mute. Updates: 1 freq, 5 PTY, 13 RT, 14 = nombre de **preset** (no PS), 21 estéreo.
  - **Pega:** según `sys.fyt.radio_type` (`r0/f.java:230`): tipo 1 escribe tramas al MCU (`88 55 LEN XOR`); tipos 3/4 solo reenvían al canal 28 (probablemente `com.syu.radio`, que no tenemos). El Teyes de abril era **tipo 4** → sin la app OEM seguramente no haría nada.
  - Siguiente: pedir `com.syu.radio` del mismo equipo (`pm path` + `adb pull`) o una app sonda que haga bind + `cmd(3)` y saque logcat `radio`.
- **El «7862» es plataforma 6315** (la del Teyes de la sonda) e incluye `mcuall6315.bin` (firmware MCU): material FYT.
- **Limpieza (borrado definitivo, aprobado por Jaime):** `7862/AllAppUpdateA12.zip` (idéntico al `.bin`), `7862/OneDrive_2026-03-23.zip` (ya descomprimido), `6315_1/_work/*.new.dat` (regenerables de los `.br`), `8667/extracted/{system_apps,system_full,vendor_full,product_apps}` (se sacan de los `.img`, que quedan) y las APKs de prueba 4.5.2/5.7.x del 8667. ~11 GB liberados.

## Hecho reciente (2026-12-19 — MT8163 arrancaba en 87.5, 6.0.1-alpha3)
- **Síntoma:** en el MT8163 cada arranque salía 87.5 y no la última emisora. **Arreglado y probado en el coche por Jaime.**
- **Causa:** en modo directo (v6) `fmradio.getFreq()` ya da 87500 tras el encendido, y `postInitAction` (`MainActivity`) solo sintonizaba `pref_last_freq` si `getCurrentFreq() <= 0` o en QS6/K706/Jancar. Mismo fallo que el de K706/QS6 de la 5.0.6, nunca aplicado a MT8163.
- **Cambio:** `FM_MT8163` entra en la comparación con `pref_last_freq`, en el refuerzo a 1,4 s y en la re-sintonía de la guarda de 6 s (`FrequencyChangeCoordinator`). **No** entra en la guarda «Bootstrap persist» de 87.5/87.6: bloquearía guardar RockFM 87.6 llegando por seek/volante/presintonía (el chip MT8163 arranca siempre en 87500).
- **APK:** `_RELEASES/OpenRadioFM - v6.0.1-alpha3-TEST.apk` (versionCode 77, MD5 `02038F45…`, firma debug de siempre). Incluye también todo lo de la alpha2 de K706.
- **K706 (alpha2):** el usuario confirma luces automáticas y modo noche; faltan llamadas, Bluetooth, cierre y reconexión.
- Pendiente K706: la guarda «Bootstrap persist» impide guardar un 87.6 real alcanzado por seek/volante (solo `gotoFreq` marca `userRequestedFreqKhz`).

## Hecho reciente (2026-12-17 — motor K706, 6.0.1-alpha2)
- **Código** en `main` desde el 21-dic (commit `5e12a099`).
- **APK:** `_RELEASES/OpenRadioFM - v6.0.1-alpha2-k706-TEST.apk` (versionCode 76, MD5 `edbf733c…`, misma firma que la 6.0), con copia y guía `PRUEBAS_alpha2.txt` en `..\02_DISPOSITIVOS\K706_test\`. Mensaje para el usuario redactado el 17-dic. La alpha1 (solo luces) queda sustituida.
- **Origen:** a un usuario de K706 el modo noche por luces le iba al revés. En la radio original `0x22` = 00 encendidas / 01 apagadas → `pref_hw_lights_invert` pasa a **true** por defecto.
- **También cambia:** tras una llamada, un GAIN de foco o desconectar el Bluetooth, la FM solo vuelve si sonaba; `closeDevice()` quita el `IMcuListener`; el vigilante MCU se rearma tras «PowerOff»; reconexión a `mcu_service` (2 s, 60 intentos); `0x23` es freno de mano (antes, marcha atrás) y la marcha atrás va por `com.qf.action.BACKCAR_START/STOP`; `0x41` es CAN, no señal; PS/RT con UTF-8 válido o `RdsEbuCharset`; interruptores de ingeniería con las claves reales.
- **Comprobado:** `assembleRelease` OK y 7 pruebas en PC (incluidas tramas reales). **Nada probado en un K706.**
- **Informe:** `INFORMES/AUDITORIA_K706.md` (fuera de git), con prioridades y líneas de antes de los cambios. Sintonía, RDS, canal y mute ya no dependen de la radio original; queda el botón RADIO.
- **Registro:** etiquetas `K706_CAR`, `K706_CALL`, `K706_BT`, `K706_MCU`, `K706_CHAN` (BÁSICO) y `K706_RDS` (MEDIO). Se activa en ingeniería (pulsación larga en GPS).

### Próximos pasos K706
1. ~~Llamadas~~: resueltas y probadas con la alpha5.
2. Sin probar: abrir la app con una llamada en curso (relanzaría la FM), llamadas con Android Auto/Zlink, y ceder el audio a otra app de música.
3. Cortes de audio (en la alpha2 el tester **no** notó cortes al cambiar de emisora): en los registros de abril, pedir el foco hace que el sistema ponga el canal 4 y luego forzamos el 2. Comparar `canalAntes`/`canalDespues` antes de tocarlo.
4. Aparte: región fija en Europa (la original lee `persist.sys.radio_area`), redondeo a 100 kHz (parece a propósito), deslizador de sensibilidad sin efecto, botón RADIO, código Broadcom/QF muerto.
- No tocar el PTY: el byte 2 es el correcto según tramas reales, aunque la original lea el 1.

## NWD: al cerrar la app se calla la radio — 2026-12-15 (alpha17 probada OK por Jaime, commiteada)
- **APK:** `_RELEASES/OpenRadioFM - v6.0-alpha17-TEST.apk` y en `H:\` (MD5 `503460d1…`, versionCode 73). Incluye también lo del V7.
- **Problema (Jaime):** al quitarla de recientes o con el botón apagar, la radio seguía sonando.
- **Causa:** de recientes, segura: el servicio no tenía `onTaskRemoved` y la fuente se quedaba en radio. Del botón, **sin confirmar**
  (no hay registro): pedía fuente 0 pero dejaba servicio y sesión en PLAYING, y un «play» del launcher la volvía a encender.
- **Cambio (solo QS6/NWD):** `MainActivity.powerOffNwd()` y `RadioMediaService.onTaskRemoved()` → `shutdownNwd()`: suelta la fuente,
  cierra motor, sesión, foco, teclas y notificación, y para el servicio. `QS6Engine.release()` solo actúa una vez, no toca la fuente
  si no es la radio y comprueba a los 0,8 y 1,8 s (log «Cierre: fuente = N»).
- **Kernel NWD:** en `ACTION_APP_IN_OUT` la salida es operación **2**; la 0 que mandamos se ignora. No usar la 2: la pila guarda la
  radio dos veces (por `REQUEST_CHANGE_SOURCE` y por `APP_IN_OUT`) y al quitar una vuelve a encender la otra. Vale `REQUEST_CHANGE_SOURCE` 0.
- **Probar:** apagar y recientes → silencio y sin notificación; reabrir → suena sola; inicio, Atrás y otra app → sigue sonando;
  girar/cambiar diseño → no se corta; con Spotify o Bluetooth sonando, quitar la app → no se cortan; volante tras cerrar → no la enciende.
- **Límite:** «Forzar detención» o el limpiador de memoria no avisan a la app.

## Junsun V7 / MT8768 como en la 5.8 — 2026-12-15 (commiteado; V7 sin probar en equipo)
- El modo directo de la v6 solo arranca si el chip es MT8163 (`MT8163Engine.isDirectModeSupportedChip()`: Build.HARDWARE/BOARD
  y `ro.*platform`). El V7 y cualquier chip no reconocido van por `com.hcn.autoradio` (contrato V31), sin puente ni permiso de
  micrófono. El interruptor de modo ingeniería sale apagado y bloqueado en esos equipos.
- **APK:** `_RELEASES/OpenRadioFM - v6.0-alpha16-TEST.apk` (MD5 `6d7af712…`, versionCode 72); sin instalar en ningún equipo. Sustituida por la alpha17.
- **Comprobar en MT8163:** logcat `MT8163Engine` → «Chip [...]: modo directo permitido» (si no reconoce el chip, usaría la radio original).
- No tenemos firmware ni APK de radio del V7; solo el parche de Csaba (`02_DISPOSITIVOS/MT8768`).

## NWD sin la radio original — 2026-12-15 (rama `v6`, `a61e096f`…`8f1b4ffc`)
- **APK:** `_RELEASES/OpenRadioFM - v6.0-alpha15-TEST.apk` (MD5 `1b51aa3a…`, versionCode 71), instalada en el G5
  y arranca bien. Icono con el dial al 88 % (`ESCALA` en `branding/generar_logo.py`). Detalle y medidas: `INFORMES/INDEPENDENCIA_NWD.md`.
- **Hecho:** AutoScan y su parada por MCU; detección de radio en MCU (`0x0E` + trama 03; si no contesta, AIDL) sin vincular
  el servicio OEM; NWD reconocido por `com.nwd.kernel`; FM/AM con `0x0C`/`0x0D` y teclas 0x2C, 0x2D, 0x48, 0x49, 0x5B
  (TA e INTRO no); frecuencia al CAN solo si el servicio OEM no está.
- **AutoScan en NWD:** no guardaba nada (sin RSSI y casi sin RDS). Ahora vale la parada del seek con piloto estéreo, con
  parada mínima de 4,4 s; FM1 → FM2 sigue donde iba (antes volvía a 87,5). Probado: 18 en FM1 + 3 en FM2, para en 108,0.
  **Límite:** una emisora en mono y sin RDS se salta (COPE 91,3). Los otros motores siguen volviendo a 87,5 (sin tocar).
- **Cuadro «Buscar stream»:** campos y botón alineados (`StreamSearchField`). Probado.
- **Estado del coche (10:57):** Jaime usa **Agama** (se elige en Ajustes del vehículo → Configuración → «Default Theme»; manda
  sobre el ajuste de inicio de Android). `com.nwd.radio` y `.service` **reactivados**, pero siguen en `stopped=true` por el
  `am force-stop` de la prueba: el servicio OEM no arranca solo hasta abrir una vez la radio original.
- **Launcher oficial (`com.android.launcher`) vacío** desde el reinicio: vivo y sin cierres, `drag_layer` invisible. Espera un
  mensaje de «carga terminada» (`MSG_FIRST_SHOW_LAUNCHER`) que no llega. Sigue igual con la OEM reactivada; **causa sin
  confirmar** (por probar: abrir la radio original una vez, reiniciar y elegir el launcher oficial). No usar `force-stop` más.
- **Decisión de Jaime:** que los usuarios no se líen → no pedirles que desactiven la radio original.
- `pm enable`/`disable` tarda en guardarse: esperar ~20 s antes de reiniciar o se pierde.
- IP del equipo (adb wifi, puerto 5555): cambia entre sesiones; mirarla en el propio equipo (datos concretos en notas locales).
- Memorias de antes del AutoScan: `/sdcard/RadioLogos/favoritos_20261215_084433.fav` (18 de FM1);
  cargadas de nuevo a las 10:57, así que las del AutoScan ya no están.
- **Sin probar:** sonido y arranque en frío completos sin la OEM; sonido en AM (la OEM avisa al DSP `ak7604`, nosotros no); cuadro;
  volante físico, llamada, marcha atrás y streaming↔FM sin la OEM; respaldo AIDL (no hay equipo).

## Hecho reciente (2026-12-14, última hora)
- **APK de prueba:** `H:\OpenRadioFM - v6.0-alpha14-stream-volante-TEST.apk` (MD5 `432C1DD6…`; copia en `_RELEASES\`).
  Sustituida por la alpha15 (arriba).
- **MT8163 probado por Jaime: todo funciona** (FM, streaming). Se quita el aviso «si la FM no responde, cierra la app»
  al volver de streaming a FM (`OnlineStreamManager`, cadena `mt8163_stream_stopped_restart_hint` borrada en todos los idiomas).
- **Stream por emisora (probado en el NWD: OK):** botón **STREAM** en el diálogo de editar emisora (entre LOGO y
  ORIGINAL) → `DialogManager.showStreamSearchDialog`: nombre / país (español, inglés o código) / ciudad →
  `RadioRepository.searchStreamCandidates` (radio-browser, `hidebroken`, por clics; la ciudad no filtra, ordena:
  radio-browser no tiene campo ciudad). Se guarda en `USER_STREAM_<kHz>` (prefs `RadioStationNames`), aparte de
  `STREAM_<kHz>` (caché de Supabase), y nunca se sube. **ORIGINAL** → `resetStreamToDefault`: borra los dos y vuelve
  a pedir el de Supabase. Diálogo arriba con los campos en una fila (el teclado tapaba los campos en el coche).
  Cadenas nuevas solo es/en. La búsqueda funciona aunque esté el modo offline (acción explícita del usuario).
- **radio-browser:** `at1`, `nl1` y `fr1` caídos (14-dic). `RadioBrowserClient` usa `de1` + espejos `de2`, `fi1`,
  `all`, con User-Agent `OpenRadioFM/<versión>`; arregla también la búsqueda antigua de logos (`WebRadioSource`).
- **Volante NWD con la app delante:** el sistema **no** pasa las teclas del volante a la Activity
  (`McuKeyReceiver: enable_android_key = 0`): solo llegan por `com.nwd.action.ACTION_KEY_VALUE` al receptor de
  `RadioMediaService`, delante y detrás. Un intento de ignorarlo con la app delante se deshizo. Las frecuencias ya
  iban bien (memorias de FM1), pero la etiqueta quedaba en FM2.
- **Por qué FM2** (smali de `8925_Carkit_RadioService_VP2.2.7`, `RadioManager.setCurrentFrequency`): el MCU no tiene
  orden para elegir FM1/2/3 dentro de FM (solo 0x0C/0x0D para pasar FM↔AM) e ignora la banda de la trama de
  sintonía; tras el `prefeb()` OEM se queda en FM2. **Arreglo (sin probar):** `QS6Engine` fija la subbanda FM que
  pidió la app (`sPinnedFm*`, estático) y la muestra mientras el MCU siga en esa frecuencia; se suelta al cambiar de
  frecuencia o con `bandCycle`. El MCU sigue creyendo FM2 (no afecta).
- jadx 1.5.0 se cuelga con ese APK OEM; `apktool d -r` (en `_ASSETS/descompilados/herramientas/`) va bien.

## Estado de la 6.0 (2026-12-15; la actual es la 6.1)
- **Release:** https://github.com/kapi21/OpenRadioFM/releases/tag/v6.0. APK `_RELEASES/OpenRadioFM — v6.0.apk`: versionCode 74, 8,4 MB,
  firma = clave debug de Android, la misma que la 5.8 (SHA-256 `6d023766…`). Tag `v6.0` → `75230fdd`: la release se borró y recreó al
  cambiar la licencia. `main` y `v6` con push, en el mismo commit.
- **Licencia: GPL-3.0 desde la 6.0** (LICENSE, README, CHANGELOG, pies de la web). La 5.8 y anteriores siguen en Apache 2.0.
  **Falta el OK por escrito del colaborador del V7** (HcnApiFactory / HcnV31Api parten de un parche suyo).
- **Web** (https://kapi21.github.io/OpenRadioFM/): v6.0 en los 8 idiomas, icono Dial, estética Dial (CSS al final de `docs/css/style.css`),
  favicon, tarjetas «Stream por emisora» y «Sin la radio original», sección «Dispositivos compatibles» (probados en 6.0: NWD y MT8163;
  V7 como la 5.8; K706, SPD, Jancar, FYT y MTK8259_8667 sin probar). Imágenes V5 en español arregladas. Traducciones revisadas con Antigravity.
- **Agradecimientos de la 5.8: quitados** de la release, README, CHANGELOG y web (decisión de Jaime). **Siguen en la app** (diálogo «Acerca de»,
  `dialog_about.xml`, cadenas `about_contrib_*` en todos los idiomas) y en comentarios del código: quitar en la próxima actualización.
  Las citas antiguas del README (p. ej. «Csaba Edition») se dejan a propósito.
- Descartado: cerrar la app (se eligió GPL-3.0); la sospecha de que NavRadio copia avances (sin pruebas; Jaime lo dejó).
- Ollama (`qwen3.5:9b`) falla con datos (borrador del CHANGELOG lleno de errores): solo para estilo. Antigravity (`agy -p`) revisó bien textos.

## Pendiente tras la 6.0
1. Probar la actualización 5.8 → 6.0 en un equipo (debería instalarse encima por la firma; sin comprobar).
2. Confirmar GPL-3.0 con el colaborador del V7.
3. Próxima actualización (6.0.1): ~~quitar agradecimientos de la app~~ (se quedan, decisión de Jaime del 20-dic, con los testers K706); cadenas nuevas (STREAM, buscador) solo están en es/en. Añadir en «Acerca de» una línea con la licencia (GPL-3.0) y el enlace al código: el APK 6.0 no lleva ningún aviso de licencia dentro.
4. Publicar el mensaje en el grupo de Telegram de Radios Android (borrador hecho en la sesión).
5. K706: llamadas OK con la alpha5 (arriba). Recomendable pasar la build al de MTK8259_8667 (siguen sin probar SPD, Jancar, FYT, MTK8259_8667 y V7).
7. Issue de un desarrollador (BRAXIII) sobre RDS en RK3326/RK01: respuesta redactada en la sesión (clase oculta `android.radio.RadioPlayer` + callback HCN, sin probar en RK01); publicarla si no se ha hecho. Historial con APKs antiguos: se deja (reescribirlo rompería tags y hashes).
8. ✅ **Hecho en la 6.1 — modo online continuo (pedido por Jaime el 20-dic-2026):** con internet y el botón cloud activado, el usuario pasa de memoria en memoria usando solo los enlaces stream, sin volver a la FM, hasta que desactive el botón cloud. Si hace seek, el modo online se desactiva (vuelve a FM). Decidido por Jaime (20-dic): una memoria **sin enlace stream vuelve a FM** (y el modo online se desactiva); el modo **no se recuerda** al reabrir la app: arranca en FM hasta que el usuario vuelva a pulsar el botón cloud. **Activación (decidido 20-dic): el propio botón cloud es el interruptor del modo**, sin opción en menús (el de opciones está saturado): pulsación corta = entrar/salir de online (hoy ya pone/para el stream de la emisora actual, `StreamingUiCoordinator.java:162`); el cambio es que al cambiar de memoria con el stream sonando siga en online en vez de volver a FM. La pulsación larga sigue siendo «recargar datos de la emisora».
9. **Próxima release — reorganizar el menú de opciones, opción B (decidido por Jaime el 20-dic-2026). HECHO en la rama `menu-opciones` (ver arriba), falta probar y commit.** Los agradecimientos se quedan en la app (Jaime, 20-dic). Auditoría: `dialog_premium_settings.xml` + `DialogManager.showPremiumSettingsDialog()` (botón `btnExtra1`); hoy 23 filas en una lista con scroll. Objetivo: ~9-10 filas.
   - **Limpieza:** quitar la sección «Automatización por hardware» del menú (ya está en `K706EngineeringDialog`, mismas prefs `pref_hw_*`; además `pref_dev_mode_enabled` nunca vuelve a false — `ControlPanelManager.java:234` — y sus 3 textos son literales sin traducir). Quitar `switchLogosOnline` (redundante: al salir de offline se fuerza true). Modo noche automático + horario + logos nocturnos → una fila «Modo noche» con su diálogo. «Ocultar controles» solo visible en layout 3 y «Lado de presets» solo en layout 2. «Acerca de» + «Agradecimientos» → una (los agradecimientos salen de la app en la 6.0.1). Traducir nombres de skins (`ThemeManager.java:24-36`) y el toast «DEVELOPER_MODE: [UNLOCKED]».
   - **Submenú «🎨 Apariencia»:** tarjeta que abre su propio diálogo con tema, tipografía, fondo, iconos, números de presets, relieve HD, logo superior, modo noche y lado de presets.
   - **Menú principal resultante:** Apariencia · Barra de estado · Bucle de presets · Indicador de señal · Modo fuera de línea (+ proveedor de logos y contribuir si online) · Idioma · País · Historial · HiHack · Motor y mandos del volante · Acerca de.
10. **Próxima release — limpieza de layouts (auditoría 20-dic-2026, decidido por Jaime).** En uso: V2 (`activity_main`, por defecto), V3 (`activity_main_v3`, `pref_layout_v3`) y Simple (`activity_simple_radio`, `pref_layout_simple`), cada uno con copia en `layout-sw720dp`. Hoy el layout solo se cambia con pulsación larga en LOC/DX (`ControlPanelManager.java:182` → `MainActivity.toggleLayoutMode()`, ciclo V2→V3→Simple) o en el logo en Simple (`SimpleLayoutManager.java:80/87`).
   1. **Quitar código muerto:** `activity_minimal_radio.xml` + `MinimalLayoutManager.java` (+ `pref_layout_minimal`), `StandardLayoutManager.java`, `item_preset_card_v3.xml`, `rightWidgetSlot` de V3 y `mIsMinimal`. **`widget_openradio.xml` se deja** (decisión de Jaime).
   2. **Selector de layout en el submenú «🎨 Apariencia»** (tarea 9); «Lado de presets» visible solo en V2 y «Ocultar controles» solo en V3. El gesto de pulsación larga se queda como atajo.
   3. **Quitar las copias sw720dp de V3 (difiere 4 líneas) y Simple (36)** pasando las diferencias a `values-sw720dp/dimens.xml`. La de V2 (380 líneas distintas) se queda.
   4. **Detalles:** una sola comprobación de V3 (`mIsV3` frente a `isV3LayoutActive()`); usar `AppConstants.PRESETS_COUNT` en vez del 18 fijo (`MainActivity.java:2055`); presets y barra de 13 botones de V2/V3 compartidos con `<include>`.
   5. **Pendiente de capturas en equipos reales:** solo V3 se ajusta a la densidad (`MainActivity.adjustLayoutForDPI`, :3312); V2 y Simple usan medidas fijas. No tocar sin capturas de 1024x600, 1280x720, 1920x720 y vertical.
6. Revisión del repo (15-dic): pendiente sustituir la fuente propietaria `Formula1-Bold_web_0.ttf` del editor web (`docs/editor/`) por una libre y confirmar la licencia de `DS-DIGI.TTF`. IPs y serie ya quitados.
**Puede esperar:** emisoras en mono en el AutoScan; botones recortados en «Editar nombre de emisora»; nombres RDS a medias
(«TENAAL» en 105,9 y 107,1); R8; emojis de las tarjetas nuevas de la web (se ven apagados); cifra «12 idiomas» de la web frente a 13.

## Limpieza del repo en GitHub — 2026-12-14 (noche)
- **`main` (`976da978`, con push):** fuera 298 de 300 fuentes de `docs/editor/ttf` (el editor solo usa
  `DS-DIGI.TTF` y `Formula1-Bold_web_0.ttf`), imágenes v5 del README en JPG, 13 enlaces rotos del README
  quitados. Notas internas **fuera de git, siguen en disco** (en `.gitignore`): `AGENTS.md`, `.continue/`,
  `INDICE.md`, `HANDOFF_K706_ROOT.md`, `_ARCHIVO/`, `scratch/`, `tools/gen_main_activity_bootstrap.py`.
- **Ramas remotas borradas:** `5.2.2`, `5.5-offline`, `5.2.0.MCU`, `K706_Root` (ya en `main`). Quedan `main`
  y `v6`. Releases y tags intactos; historial sin reescribir (clon ~485 MB).
- `main` fusionada en `v6` en local (`4917602d`).
- `v6` subida a `origin/v6` el 15-dic con permiso de Jaime; sigue sin fusionar en `main` ni publicar.
- Issues abiertas sin tocar: #14 «Frequency Freeze», #15 compatibilidad Aycetry 9109S-4G.

## Tarde 2026-12-14 (rama `v6`, `13eed8cf`…`60282d7c`)
- **APK 13,9 → 8,3 MB:** fuera Compose, media3 dash/rtsp/okhttp y `ic_app_logo_p2.png`. FM y streaming
  probados en el NWD; falta mirar el pack de iconos de color.
- **Volante NWD en segundo plano:** teclas `0x3E`/`0x3F` (CAN) vía `com.nwd.action.ACTION_KEY_VALUE`. El
  receptor se registra ya en `RadioMediaService.onCreate`. La radio OEM atiende la misma tecla con
  `prefeb()` (memorias de la MCU, recorren FM1..AM2) → `handleNwdSteeringPresetKey` aplica nuestra memoria
  450 ms después. Probado OK; queda la etiqueta FM2 (la MCU no vuelve a FM1 con la sintonía dentro de FM)
  y un instante del 87,5 OEM. Decidido dejarlo así (FM2: arreglo nuevo arriba, sin probar).
- **Motores sin HU** (según firmware descompilado; sin probar): SPD, Jancar, FYT y K706. Pendientes que
  necesitan equipo o issues: doble camino tune/seek de Jancar (se mantiene a propósito), mute de TS/MTK8259
  (`Mute()` siempre silencia), canal SYU de FYT. (Charset RDS y vigilante del K706: en la 6.0.1-alpha2, sin probar.)
- **MT8163 volante:** sin cambios. Ya lo recibe la MediaSession; posible `McuManager.setOnEventListener`
  (sin permiso en el framework volcado) para diagnóstico cuando haya un usuario con mandos.
- Pendiente de la revisión: R8 (reglas `-keep` en el informe), código muerto, clase base de motores,
  conversión de frecuencias común, polling de SPD en el hilo principal.
- Informe completo: `INFORMES/REVISION_MOTORES_Y_APK_2026-12-14.md` (fuera de git).

## NWD (QS6 G5) directo al MCU — 2026-12-14 (rama `v6`)
- **APK de ese día (la actual es la alpha17):** `6.0-alpha14-nwdsrc` (versionCode 70) en `_RELEASES/`, probada en el HU NWD (G5 «bengal»,
  Android 13, adb wifi (IP en notas locales); el puerto cambia cada vez: Opciones de desarrollador → Depuración inalámbrica;
  la conexión se cae a menudo). Lleva también todo lo de MT8163 (alpha9). Probado: seek sin abrir el buscador, nombres
  correctos, sonido continuo, llamada, marcha atrás, arranque en frío; sin cierres en `logcat -b crash`.
- **Órdenes** por `com.nwd.kernel` (`IKernelFeature.request`, tramas `F0 len 03 dt 00 … CS`). **Estado** también directo:
  `Qs6KernelMcuClient` se registra con `registCallback` (transacción 2) como `IKernelCallback` (tipo 03) y `QS6Engine.handleKernelFrame`
  lo interpreta. El AIDL `com.nwd.radio.service` y `Settings nwd_radio_*` quedan solo de respaldo (`mDirectRx`).
- **Tramas entrantes** (`F0 len 03 dt 01 datos… CS`, datos desde el byte 5): 02 seek (2 buscando/1 parado, solo interno:
  avisar a la UI abría el buscador); 03 `band, prefab, freq LE (10 kHz), PS 8 bytes`; 05 LOC (near = bit0==0); 06 piloto
  estéreo; 07 ajuste ST; 08 máscara RDS (0x01 AF, 0x02 TA, 0x08 TP, 0x80 RDS on); 0A límites de banda;
  0C memorias; 0D PTY; 10 RT (64 bytes EBU, `RdsEbuCharset`). Petición de estado completo: dt 0x0E.
- **Ojo:** mientras no engancha el RDS nuevo, el MCU repite el PS de la emisora anterior en todas las tramas 03 →
  lo filtra `NwdRdsGate` (el bit 0x08 es TP, no sirve de puerta). Estéreo es la acción (9, on/off), no dt 0x10.
- **TA desactivado en NWD:** al activarlo la radio barrió el dial sola y se abrió la app OEM.
- Sonda de depuración solo-adb: `Qs6KernelProbeReceiver` (ver `INFORMES/PRUEBA_KERNEL_NWD.md`, fuera de git).
  Auditoría: `INFORMES/AUDITORIA_NWD.md`.
- **Fuente de audio (adb 14-dic):** el gestor de fuentes del kernel (`nwdapp_SourceMgr`, proceso `com.nwd.kernel.setting`)
  apunta la radio (AppId 8, SourceId 4) a **`com.nwd.radio`** aunque la pida OpenRadioFM, y en algunos cambios hace
  «need to start app» → probable causa de que se abra la app OEM (TA, y quizá cámara/llamada/arranque: por probar).
  La app OEM tiene `KEY_ExitSource_ByBackKey=1`: al salir con Atrás pasa la fuente a 0 (launcher); OpenRadioFM la
  recupera si vuelve al frente (270 ms), si no se queda muda. `responseSourceState` no llegó a nuestro callback.
  Cerrar la app OEM desde recientes también la pasa a 0. **alpha14:** con OpenRadioFM en pantalla se recupera
  (observador de `mcu_current_source` + al volver al frente) y al sintonizar/seek se pide la fuente si no es la radio;
  en segundo plano no (source 0 también es Spotify/BT). Probado: vuelve en <1 s.
- **Probado 14-dic:** llamada y marcha atrás con OpenRadioFM sonando → el audio vuelve y no se abre la app OEM (en el
  log no hubo cambio de fuente; el HU tiene «seguir sonando» en marcha atrás).
- **Probado 14-dic:** arranque en frío del coche → no se abre la app OEM. Memoria «CaTEN…» ya corregida.
- **Pendiente NWD:** quitar los parches de arranque del 87,5 si el reenvío de sintonía basta; decidir cuándo quitar
  el respaldo AIDL (tras más uso de la alpha14).

## v6 en marcha (rama `v6`, 17+ commits por delante de `main`, **pusheada a `origin/v6`** el 2026-12-14)
- **MT8163:** alpha4–9 **sin probar en el HU** desde la alpha3. Para probar, mejor la alpha14 (incluye MT8163 + NWD;
  en `H:\` solo están alpha9, alpha10 y alpha11). Instala encima de la 5.8 (misma firma debug).
- **Qué probar:** permiso de audio al abrir → FM suena sin `com.hcn.autoradio`; mute que se queda; FM ↔ streaming;
  notificación (logo, MHz, flechas, botón de sonido que cambia, abrir sin duplicar la app); icono nuevo
  (si sale el viejo, caché del launcher → reiniciar). Con adb: que NO aparezca `Start proc ...com.hcn.autoradio`.
- **Cómo funciona MT8163 en v6:** el audio FM de esta ROM es un bucle digital (`AudioRecord` fuente 1998 →
  `AudioTrack` MUSIC) que montaba la app OEM. Ahora lo hace `mt8163/FmAudioBridge`, y el control va por el
  binder `fmradio` (`mt8163/FmRadioBinder`) + `HiddenRadioPlayer`. Modo directo **por defecto**
  (`MT8163Engine.isDirectModeEnabled`); vuelve solo a HCN si no hay `fmradio` con interfaz
  `android.radio.IRadioPlayer` o falla `RadioPlayer`. El cierre forzado al volver de streaming lo causaba la app OEM.
- **Hecho en v6 (alpha4→9):** sin bind ni despertar de la app OEM; permiso de micro con explicación; eventos
  RadioInfo; fuga de `RadioRepository`; selector de motor (6/7 y TS); imágenes (APK 20,5→13,4 MB);
  **logo nuevo «Dial»** (`branding/`, ver `branding/LEEME.md`; originales v5 en `_ARCHIVO/iconos/`, fuera de git);
  notificación revisada; receptores con flag de exportación; receptor de depuración K706 con permiso DUMP;
  fallos de la revisión con Antigravity y Cursor (mute que se deshacía, callback perdido al recrear, carreras del
  puente, etc.). Detalle en los mensajes de commit de `v6`.
- **Pendiente conocido:** si el usuario deniega el micro, la FM queda muda (solo aviso); el interruptor de
  compatibilidad (modo ingeniería) exige «Forzar detención»; estéreo marcaba mono en 91.3 (señal débil; 96.9 OK);
  cadenas nuevas solo en es/en; solo hay un test de ejemplo.
- **Siguiente tras validar alpha9:** partir `MainActivity`/`DialogManager`, `contentDescription` en la UI,
  traducir cadenas nuevas (posible tarea para Cursor en modo agente), decidir cuándo quitar el código HCN,
  merge a `main` y release 6.0.
- Auditoría y plan por fases: `INFORMES/AUDITORIA_V6.md` (fuera de git). Volcado del framework y logs del HU:
  `..\02_DISPOSITIVOS\Mt8163_RE\framework_2026-12-13\`.
- Herramientas: compilar con PowerShell `.\gradlew.bat assembleRelease` (desde Bash falla por la «@» de la
  ruta). Segunda opinión: `agy -p "…"` y `cursor-agent -p "…" --trust --mode ask` (solo lectura). HU por adb
  wifi, puerto 5555 (adb en `..\03_HERRAMIENTAS_Y_RECURSOS\tools\platform-tools\`; lento, ~60 KB/s).

Workspace `K706_RE`: RE/firmware de autoradios Android. Trabajo activo: **OpenRadioFM**. Mapa de carpetas: `INDICE.md` (aquí y en `K706_RE\`).
Otros handoffs (no activos): `..\02_DISPOSITIVOS\Junsun V9 Plus\README_SPD_HANDOFF.md`, `HANDOFF_K706_ROOT.md` y `_ARCHIVO/handoffs-historicos/` (solo en local, fuera de git desde 14-dic), `_DOCS/` (histórico).

## Objetivo actual
**v6** (rama `v6`): MT8163 y NWD independientes de la app OEM + pulido. `main` sigue en v5.8 (release `ac0ca3ee`).

---

## Estado

| Ítem | Valor |
|------|--------|
| Rama | Trabajo en `v6`; código subido: 6.0-alpha15; alpha17 en local sin commit; `main` = `origin/main`, en 5.8 |
| Release GitHub | **[v5.8](https://github.com/kapi21/OpenRadioFM/releases/tag/v5.8)** (Latest) |
| Commit tag `v5.8` | `ac0ca3ee` |
| App en tag | `5.8` / versionCode `55` |
| Web | https://kapi21.github.io/OpenRadioFM/ (`docs/`) |
| Release anterior | `v5.6-fusion` |
| Tag local histórico | `v5.7` (solo local; absorbido en 5.8) |

### Hecho reciente (2026-12-13 — ordenación, sin borrar nada)
- `K706_RE\` reorganizada: `01_ACTIVO` (vacía; `OpenRadioFM` se queda en la raíz por rutas absolutas), `02_DISPOSITIVOS` (chips/firmwares, incl. `K706_estudio_radio_nativa` = antigua `K706_RE\K706_RE`), `03_HERRAMIENTAS_Y_RECURSOS` (`tools`, etc.), `99_TEMPORALES`. Ver `..\INDICE.md`.
- Aquí: nuevo `_ARCHIVO/` (`handoffs-historicos`, `logs-y-capturas`, `iconos`, `temporales`) y `_ASSETS/descompilados/` (`v5_apktool`, `v5_jadx_out`, `herramientas`). Se quedan en la raíz `1.png`–`6.png` (README), `HANDOFF_K706_ROOT.md` (enlazado) y `scratch/`.
- Rutas corregidas: `debug_logs_*.bat` (adb en `03_HERRAMIENTAS_Y_RECURSOS\tools\platform-tools`; no ejecutados tras el cambio), línea del APK MT8163 de este HANDOFF y un comentario en `MTK8259_8667RadioManager.java`. No se compiló.
- Commit `9dea3701` pusheado a `origin/main`.
- Sin decidir: duplicados (4 × `Radio_Original.apk`, `analysis_temp` = `temp_docx`, `key_openradiofm` en dos sitios; `key_openradiofm` y `api supa.txt` son sensibles, no publicar) y qué hacer con `01_ACTIVO`.

### Hecho (sesión 2026-11-19)
- Publicado **v5.8** con todo lo post-`v5.6-fusion` (V7 + WIP MTK8259_8667 / K706 / MT8163 / NWD).
- Naming público: QS6 → **NWD (QS, G5)**; 8667 → **MTK8259_8667**.
- Agradecimientos: Csaba, Luis @luisfandi, Al @a87lv (web, release notes, About en código).
- Mensaje Telegram preparado (no técnico).
- Decisión: no regenerar APK 5.8 solo por textos About.

### Pendiente (próxima sesión)
1. Feedback HW con APK **5.8** (MT8163, MTK8259_8667, K706, NWD).
2. Luces K706: invertidas por defecto en la 6.0.1-alpha2, falta confirmarlo en coche.
3. Vigilar anti-rebote NWD (`poll settings: ignorando freq`).
4. Fuera de alcance: Magisk K706 root, Z-Link/AA, BT/HFP.

### Árbol de decisión feedback
- Luces K706: si sigue al revés → `0x22 raw=` en el registro y el interruptor INVERT_LIGHTS_SIGNAL.
- Csaba NO OK → `MTK8259_8667Engine` / `MTK8259_8667RM` / `RadioServiceController`.
- MT8163 NO OK → `PlaybackManager MT8163Engine StatusRefreshCoordinator MainActivity`.

---

## Decisiones
- **5.8** = primer GitHub Release tras `v5.6-fusion`; `v5.7` local no se publicó.
- Créditos About en `main` pero **APK de release sin ese delta** (aceptado).
- PowerOff: MTK8259_8667 = CloseRadioCh+EnterMode(0); K706 = minimizar+SetChannel(4); MT8163 = mute MCU `muteForPowerOff`;
  NWD = cierre real (`powerOffNwd`).
- Luces K706: `pref_hw_lights_invert` ON por defecto desde la 6.0.1-alpha1 (en la 6.0 publicada sigue OFF).

## Binarios
| APK | Ruta |
|-----|------|
| **Release v5.8** | `OpenRadioFM\_RELEASES\OpenRadioFM — v5.8.apk` |
| Histórico v5.7 | `OpenRadioFM\_RELEASES\OpenRadioFM — v5.7.apk` |
| Test pre-5.8 MT8163 | `K706_RE\02_DISPOSITIVOS\MT8163_test\OpenRadioFM-5.7.9-mt8163mute-TEST.apk` |

## Archivos clave
- PowerOff / mute: `MainActivity`, `PlaybackManager`, `MT8163Engine`
- MTK8259_8667: `MTK8259_8667Engine.java`, `MTK8259_8667RadioManager.java`
- K706: `K706RadioManager`, `K706EngineeringDialog`
- NWD: `QS6Engine`, `NWDTunerAdapter`
- Créditos UI: `dialog_about.xml`, `about_contrib_*` en `strings.xml`
- Web: `docs/*/index.html` (`#credits-v58`)

## Cómo verificar
```powershell
cd "C:\@MIS PROYECTOS\K706_RE\OpenRadioFM"
adb install -r "C:\@MIS PROYECTOS\K706_RE\OpenRadioFM\_RELEASES\OpenRadioFM — v5.8.apk"
```

## Riesgos
- MT8163: mute por tecla en memoria (proceso muerto → desync hasta pulsar).
- Parte del WIP 5.7.9 entró a 5.8 sin validación final en todos los HU.
- HEAD docs > tag `v5.8` (naming/créditos); APK publicado = contenido del tag.

## Historial
- 2026-11-19 (cierre): v5.8 publicada; naming NWD/MTK8259_8667; créditos web+release; About en código sin rebuild APK; msg Telegram.
- 2026-11-18: WIP 5.7.1–5.7.9; tag `v5.7` local sin publicar.
- 2026-11-14: cierre local v5.7 V7/MT8768.

## Créditos
- **Csaba** — V7/MT8768 y MTK8259_8667.
- **Luis [@luisfandi](https://github.com/luisfandi)** — K706.
- **Al @a87lv** — pruebas HW.
- **Luis M-M M (@cborgon)** — tester del K706 (6.0.1-alpha2, prueba en coche del 20-dic-2026). **En los créditos de la 6.1** como tester de esta versión (pedido por Jaime el 20-dic-2026).
- **@Jose_Francisco** — tester del K706. **En los créditos de la 6.1** (pedido por Jaime el 20-dic-2026).
