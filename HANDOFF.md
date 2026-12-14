# HANDOFF — OpenRadioFM (único handoff activo)

_Última sesión: 2026-12-14 (noche) — v6: APK 8,3 MB, motores revisados, volante NWD en segundo plano; limpieza del repo en GitHub_

## Limpieza del repo en GitHub — 2026-12-14 (noche)
- **`main` (`976da978`, con push):** fuera 298 de 300 fuentes de `docs/editor/ttf` (el editor solo usa
  `DS-DIGI.TTF` y `Formula1-Bold_web_0.ttf`), imágenes v5 del README en JPG, 13 enlaces rotos del README
  quitados. Notas internas **fuera de git, siguen en disco** (en `.gitignore`): `AGENTS.md`, `.continue/`,
  `INDICE.md`, `HANDOFF_K706_ROOT.md`, `_ARCHIVO/`, `scratch/`, `tools/gen_main_activity_bootstrap.py`.
- **Ramas remotas borradas:** `5.2.2`, `5.5-offline`, `5.2.0.MCU`, `K706_Root` (ya en `main`). Quedan `main`
  y `v6`. Releases y tags intactos; historial sin reescribir (clon ~485 MB).
- `main` fusionada en `v6` en local (`4917602d`).
- **Decisión de Jaime: `v6` sin publicar (ni push) hasta probar en MT8163.** `v6` va 7+ commits por delante
  de `origin/v6`.
- Issues abiertas sin tocar: #14 «Frequency Freeze», #15 compatibilidad Aycetry 9109S-4G.

## Tarde 2026-12-14 (rama `v6`, sin push: `13eed8cf`…`60282d7c`)
- **Instalada en el NWD** (adb `192.168.1.139:38877`) la build con todo lo de abajo (copia en `H:\OpenRadioFM - v6.0-alpha14-final-TEST.apk`, md5 `ef00eec2…`, para probar en MT8163); sigue llamándose
  `6.0-alpha14-nwdsrc` (versionCode 70): subir versión antes de repartirla.
- **APK 13,9 → 8,3 MB:** fuera Compose, media3 dash/rtsp/okhttp y `ic_app_logo_p2.png`. FM y streaming
  probados en el NWD; falta mirar el pack de iconos de color.
- **Volante NWD en segundo plano:** teclas `0x3E`/`0x3F` (CAN) vía `com.nwd.action.ACTION_KEY_VALUE`. El
  receptor se registra ya en `RadioMediaService.onCreate`. La radio OEM atiende la misma tecla con
  `prefeb()` (memorias de la MCU, recorren FM1..AM2) → `handleNwdSteeringPresetKey` aplica nuestra memoria
  450 ms después. Probado OK; queda la etiqueta FM2 (la MCU no vuelve a FM1 con la sintonía dentro de FM)
  y un instante del 87,5 OEM. Decidido dejarlo así.
- **Motores sin HU** (según firmware descompilado; sin probar): SPD, Jancar, FYT y K706. Pendientes que
  necesitan equipo o issues: doble camino tune/seek de Jancar (se mantiene a propósito), mute de TS/MTK8259
  (`Mute()` siempre silencia), canal SYU de FYT, charset RDS de K706, vigilante MCU de K706.
- **MT8163 volante:** sin cambios. Ya lo recibe la MediaSession; posible `McuManager.setOnEventListener`
  (sin permiso en el framework volcado) para diagnóstico cuando haya un usuario con mandos.
- Pendiente de la revisión: R8 (reglas `-keep` en el informe), código muerto, clase base de motores,
  conversión de frecuencias común, polling de SPD en el hilo principal.
- Informe completo: `INFORMES/REVISION_MOTORES_Y_APK_2026-12-14.md` (fuera de git).

## NWD (QS6 G5) directo al MCU — 2026-12-14 (rama `v6`)
- **APK actual:** `6.0-alpha14-nwdsrc` (versionCode 70) en `_RELEASES/`, **instalada en el HU NWD** (G5 «bengal»,
  Android 13, adb wifi `192.168.1.139`; el puerto cambia cada vez: Opciones de desarrollador → Depuración inalámbrica;
  la conexión se cae a menudo). Lleva también todo lo de MT8163 (alpha9). Probado: seek sin abrir el buscador, nombres
  correctos, sonido continuo, llamada, marcha atrás, arranque en frío; sin cierres en `logcat -b crash`.
- **Órdenes** por `com.nwd.kernel` (`IKernelFeature.request`, tramas `F0 len 03 dt 00 … CS`). **Estado** también directo:
  `Qs6KernelMcuClient` se registra con `registCallback` (transacción 2) como `IKernelCallback` (tipo 03) y `QS6Engine.handleKernelFrame`
  lo interpreta. El AIDL `com.nwd.radio.service` y `Settings nwd_radio_*` quedan solo de respaldo (`mDirectRx`).
- **Tramas entrantes** (`F0 len 03 dt 01 datos… CS`, datos desde el byte 5): 02 seek (2 buscando/1 parado, solo interno:
  avisar a la UI abría el buscador); 03 `band, prefab, freq LE (10 kHz), PS 8 bytes`; 05 LOC (near = bit0==0); 06 piloto
  estéreo; 07 ajuste ST; 08 máscara RDS (0x01 AF, 0x02 TA, 0x08 RDS enganchado, 0x80 RDS on); 0A límites de banda;
  0C memorias; 0D PTY; 10 RT (64 bytes EBU, `RdsEbuCharset`). Petición de estado completo: dt 0x0E.
- **Ojo:** mientras no engancha el RDS nuevo, el MCU repite el PS de la emisora anterior en todas las tramas 03 →
  PS/RT solo con bit 0x08. Estéreo es la acción (9, on/off), no dt 0x10.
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
  wifi `192.168.1.184:5555` (adb en `..\03_HERRAMIENTAS_Y_RECURSOS\tools\platform-tools\`; lento, ~60 KB/s).

Workspace `K706_RE`: RE/firmware de autoradios Android. Trabajo activo: **OpenRadioFM**. Mapa de carpetas: `INDICE.md` (aquí y en `K706_RE\`).
Otros handoffs (no activos): `..\02_DISPOSITIVOS\Junsun V9 Plus\README_SPD_HANDOFF.md`, `HANDOFF_K706_ROOT.md` y `_ARCHIVO/handoffs-historicos/` (solo en local, fuera de git desde 14-dic), `_DOCS/` (histórico).

## Objetivo actual
**v6** (rama `v6`): MT8163 y NWD independientes de la app OEM + pulido. `main` sigue en v5.8 (release `ac0ca3ee`).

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
