# HANDOFF — OpenRadioFM (único handoff activo)

_Última actualización: 2026-12-13 (noche) — arranque de la v6: auditoría + MT8163 suena sin la app OEM_

## v6 en marcha (rama `v6`, sin commit)
- Auditoría completa (motor, arquitectura, gráficos) y plan por fases: `INFORMES/AUDITORIA_V6.md`.
- **MT8163 independiente probado en HU (192.168.1.184):** el audio FM de esta ROM es un bucle digital
  (`AudioRecord` fuente 1998 → `AudioTrack` MUSIC) que montaba la app OEM. Con `mt8163/FmRadioBinder` (binder
  `fmradio` directo) + `mt8163/FmAudioBridge` OpenRadioFM **suena sola**; el sistema cierra `com.hcn.autoradio`.
  Con **MCU-first** activado, el motor enciende/apaga el puente solo (FM ↔ streaming, mute, apagado) y el mute
  ya no toca STREAM_MUSIC ni la tecla MCU. Probado en HU: todo OK (alpha3, instalada por adb).
  APK: `_RELEASES/OpenRadioFM — v6.0-alpha3-mt8163bridge-TEST.apk`. El cierre forzado al volver de streaming lo
  provocaba la app OEM (SourceService la mata/nos mata al cambiar de reproductor); sin ella no ocurre.
  Pendiente: indicador estéreo marca mono (`en_stereo:true`, `Stereo:false`) en 91.3.
- **alpha4 (`6.0-alpha4-mt8163direct`, sin probar en HU):** modo directo **por defecto** en MT8163; el motor se crea
  sin bind a `com.hcn.autoradio` (`RadioServiceController.start`, dentro del cerrojo del motor compartido) y
  `LifecycleCoordinator.onResume` ya no la despierta. Si el HU no tiene `fmradio`, vuelve solo al modo OEM.
  Permiso de micrófono pedido al arrancar con explicación. Frecuencia por `FmRadioBinder.getFreq()`, frecuencia y
  estéreo al momento por el evento RadioInfo. APK: `_RELEASES/OpenRadioFM — v6.0-alpha4-mt8163direct-TEST.apk`.
  Al probar: confirmar en logcat que NO aparece `Start proc ...com.hcn.autoradio` al abrir la app.
  Cadenas del permiso solo en es/en (resto de idiomas cae a español).
- **alpha5 (`6.0-alpha5-mt8163direct`, 14,4 MB; sin probar en HU):** alpha4 + fuga de `RadioRepository` arreglada
  (se creaba uno con 2 hilos y un `su` por cada `onModeDetected`; ahora se reutiliza y se cierra en `onDestroy`),
  selector de motor manual con índices 6/7 corregidos (8259/8667 ↔ Android estándar), iconos 1024→512 px,
  `jimmy_hacker` a JPG, `app_icon_*` sin uso movidos a `_ARCHIVO/iconos/originales_res_v5/` (originales allí).
- **alpha6 (`6.0-alpha6-mt8163direct`, 13,3 MB):** alpha5 + **logo nuevo** (concepto A «Dial»: O blanca con aguja
  naranja `#FF8C00` sobre `#141414`) en icono, iconos adaptativos, widgets, `ic_app_logo` y notificación
  (`ic_stat_openradio`, silueta blanca). Fuente y generador en `branding/` (ver `branding/LEEME.md`).
- **alpha7 (`6.0-alpha7-mt8163direct`):** alpha6 + notificación revisada (el botón silenciar no se refrescaba
  porque la guarda solo miraba título/texto/logo; flechas anterior/siguiente estaban al revés; abría otra
  MainActivity encima; sin logo ni unidad MHz; textos fijos → strings es/en; iconos vectoriales `ic_notif_*`;
  sin hora ni globo) + logotipo en créditos (`logo_openradiofm`) y README (`<picture>` claro/oscuro).
- **alpha8 (`6.0-alpha8-mt8163direct`):** alpha7 + receptores con `RECEIVER_EXPORTED/NOT_EXPORTED`
  (`MEDIA_CONTROL` ya no lo puede mandar otra app; el servicio lo envía con `setPackage`) y
  `K706McuDebugReceiver` protegido con `android.permission.DUMP` (solo adb; su comprobación de uid no servía).
- **alpha9 (`6.0-alpha9-mt8163direct`):** fallos hallados por Antigravity (`agy -p`) y Cursor CLI
  (`cursor-agent -p --trust --mode ask`, solo lectura) y verificados en el código: el mute se deshacía solo
  (StatusRefreshCoordinator comparaba con STREAM_MUSIC), al recrear la Activity se perdía el callback del
  servicio en MT8163, `FmAudioBridge.stop()` no desbloqueaba read() y el hilo viejo mataba al nuevo, `fmradio`
  sin comprobar interfaz y sin vuelta a HCN si falla RadioPlayer, permiso de micro chocando con el onboarding,
  RadioRepository cerrado bajo PresetManager, despertar HCN con el puente activo, índice 6 del selector
  (TS) nunca arrancaba, foco OEM exportado, puente sonando tras cambiar de motor.
  Pendiente conocido: si el usuario deniega el micro, la radio queda muda (solo aviso); el interruptor de
  compatibilidad exige «Forzar detención».
- Siguiente tras validar alpha9: resto de arreglos de la auditoría
  (fuga de `RadioRepository` en `MainActivity:986`, mapeo `pref_radio_engine`).
- Volcado del framework y log de la app OEM: `..\02_DISPOSITIVOS\Mt8163_RE\framework_2026-12-13\`.

Workspace `K706_RE`: RE/firmware de autoradios Android. Trabajo activo: **OpenRadioFM**. Mapa de carpetas: `INDICE.md` (aquí y en `K706_RE\`).
Otros handoffs (no activos): `..\02_DISPOSITIVOS\Junsun V9 Plus\README_SPD_HANDOFF.md`, `HANDOFF_K706_ROOT.md`, `_ARCHIVO/handoffs-historicos/`, `_DOCS/` (histórico).

## Objetivo actual
Seguimiento post-release **v5.8**: feedback de hardware y bugs menores. No regenerar APK solo por créditos About (decisión 19/11: mantener así).

---

## Estado

| Ítem | Valor |
|------|--------|
| Rama | `main` = `origin/main`; 2 archivos de código modificados sin commit desde antes del 2026-12-13 (`app/build.gradle.kts`, `K706RadioManager.java`: sin revisar) |
| Release GitHub | **[v5.8](https://github.com/kapi21/OpenRadioFM/releases/tag/v5.8)** (Latest) |
| Commit tag `v5.8` | `ac0ca3ee` |
| HEAD | solo docs posteriores al tag: `9dea3701` (ordenación, 2026-12-13) + el commit de cierre de esa misma sesión (`git log -2`) |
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
2. Si luces K706 OK con switch → valorar inversión por defecto.
3. Vigilar anti-rebote NWD (`poll settings: ignorando freq`).
4. Fuera de alcance: Magisk K706 root, Z-Link/AA, BT/HFP.

### Árbol de decisión feedback
- Luis / luces: OK → invertir por defecto; NO → logcat `MCU[0x22]`.
- Csaba NO OK → `MTK8259_8667Engine` / `MTK8259_8667RM` / `RadioServiceController`.
- MT8163 NO OK → `PlaybackManager MT8163Engine StatusRefreshCoordinator MainActivity`.

---

## Decisiones
- **5.8** = primer GitHub Release tras `v5.6-fusion`; `v5.7` local no se publicó.
- Créditos About en `main` pero **APK de release sin ese delta** (aceptado).
- PowerOff: MTK8259_8667 = CloseRadioCh+EnterMode(0); K706 = minimizar+SetChannel(4); MT8163 = mute MCU `muteForPowerOff`.
- Luces K706: `pref_hw_lights_invert` OFF por defecto.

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
