# DIARIO — OpenRadioFM

Qué se hizo cada día, lo más reciente arriba. Estado actual y pendientes: `HANDOFF.md`.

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
