package com.example.openradiofm.ui.theme;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;

import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

import com.example.openradiofm.R;

/**
 * V16.2: Sistema de Skins para OpenRadioFM.
 *
 * Gestiona la persistencia, el drawable actual y la aplicación visual
 * del skin a todas las vistas de la interfaz.
 */
public class ThemeManager {

    private static final String PREFS_NAME = "ThemePrefs";
    private static final String KEY_SKIN = "selected_skin";

    // Skins disponibles
    public enum Skin {
        NIGHT_MODE("Night Mode", "#2A2A2A", R.string.skin_night),
        DAY_MODE("Day Mode", "#EDE4D3", R.string.skin_day),
        CLASSIC("Classic", "#B0B0B0", R.string.skin_classic),
        ORANGE("Orange", "#FF8C00", R.string.skin_orange),
        BLUE("Blue", "#00A8FF", R.string.skin_blue),
        GREEN("Green", "#00D68F", R.string.skin_green),
        PURPLE("Purple", "#A855F7", R.string.skin_purple),
        RED("Red", "#FF4444", R.string.skin_red),
        YELLOW("Yellow", "#FFD700", R.string.skin_yellow),
        CYAN("Cyan", "#00CED1", R.string.skin_cyan),
        PINK("Pink", "#FF69B4", R.string.skin_pink),
        CLEAR("Clear", "#FFFFFF", R.string.skin_clear),
        WHITE("White", "#FFFFFF", R.string.skin_white);

        /** Nombre interno (inglés); para mostrar al usuario usar {@link #getLabel(Context)}. */
        public final String displayName;
        public final String colorHex;
        @StringRes
        public final int labelRes;

        Skin(String displayName, String colorHex, @StringRes int labelRes) {
            this.displayName = displayName;
            this.colorHex = colorHex;
            this.labelRes = labelRes;
        }

        /** Nombre traducido al idioma de la app. */
        public String getLabel(Context context) {
            return context.getString(labelRes);
        }
    }

    /**
     * Listener para que el manager notifique al host cuando necesita
     * ejecutar lógica que depende del contexto de la Activity
     * (como aplicar night mode colors que vive en NightModeManager).
     */
    public interface SkinAppliedListener {
        void onSkinApplied(Skin skin);
    }

    private final SharedPreferences prefs;
    private final Activity mActivity;
    private SharedPreferences mLayoutPrefs;
    private SkinAppliedListener mListener;
    private Skin mCurrentSkin = Skin.CLASSIC;

    public ThemeManager(android.content.Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE);
        this.mActivity = (context instanceof Activity) ? (Activity) context : null;
        this.mLayoutPrefs = null; // Se establece con setLayoutPrefs()
    }

    /** V16.2: Establece las SharedPreferences del layout (las mismas que usa MainActivity). */
    public void setLayoutPrefs(SharedPreferences layoutPrefs) {
        this.mLayoutPrefs = layoutPrefs;
    }

    /** Registra listener para recibir notificación post-applySkin. */
    public void setSkinAppliedListener(SkinAppliedListener listener) {
        this.mListener = listener;
    }

    // ==================== Persistencia ====================

    public Skin getCurrentSkin() {
        String skinName = prefs.getString(KEY_SKIN, Skin.CLASSIC.name());
        try {
            Skin parsed = Skin.valueOf(skinName);
            // CLEAR desactivado por ahora: evitar activación accidental
            if (parsed == Skin.CLEAR) return Skin.CLASSIC;
            // Dev kill-switch: permitir desactivar Day Mode por si no queda bien.
            if (parsed == Skin.DAY_MODE) {
                try {
                    if (mLayoutPrefs != null && !mLayoutPrefs.getBoolean("pref_dev_day_mode_enabled", true)) {
                        return Skin.CLASSIC;
                    }
                } catch (Exception ignored) {}
            }
            return parsed;
        } catch (IllegalArgumentException e) {
            return Skin.CLASSIC;
        }
    }

    public void setSkin(Skin skin) {
        prefs.edit().putString(KEY_SKIN, skin.name()).apply();
    }

    public Skin cycleSkin() {
        Skin current = getCurrentSkin();
        Skin[] all = Skin.values();
        int nextIndex = (current.ordinal() + 1) % all.length;
        Skin next = all[nextIndex];
        // CLEAR desactivado por ahora: saltarlo en el ciclo
        int guard = 0;
        while (next == Skin.CLEAR && guard++ < all.length) {
            nextIndex = (nextIndex + 1) % all.length;
            next = all[nextIndex];
        }
        // Dev kill-switch: si Day Mode desactivado, saltarlo también.
        guard = 0;
        while (next == Skin.DAY_MODE && mLayoutPrefs != null
                && !mLayoutPrefs.getBoolean("pref_dev_day_mode_enabled", true)
                && guard++ < all.length) {
            nextIndex = (nextIndex + 1) % all.length;
            next = all[nextIndex];
        }
        setSkin(next);
        return next;
    }

    public int getAccentColor() {
        return android.graphics.Color.parseColor(getCurrentSkin().colorHex);
    }

    // ==================== Skin activo en memoria ====================

    /** Devuelve el skin actualmente aplicado (en memoria). */
    public Skin getActiveSkin() {
        return mCurrentSkin;
    }

    // ==================== Drawable del Skin ====================

    /**
     * Devuelve el drawable resource ID correspondiente al skin activo.
     */
    public int getSkinDrawableId() {
        if (mCurrentSkin == null)
            return R.drawable.bg_glass_card_premium;
        switch (mCurrentSkin) {
            case NIGHT_MODE:
                return R.drawable.bg_glass_card_night;
            case DAY_MODE:
                return R.drawable.bg_glass_card_day;
            case ORANGE:
                return R.drawable.bg_glass_card_orange;
            case BLUE:
                return R.drawable.bg_glass_card_blue;
            case GREEN:
                return R.drawable.bg_glass_card_green;
            case PURPLE:
                return R.drawable.bg_glass_card_purple;
            case RED:
                return R.drawable.bg_glass_card_red;
            case YELLOW:
                return R.drawable.bg_glass_card_yellow;
            case CYAN:
                return R.drawable.bg_glass_card_cyan;
            case PINK:
                return R.drawable.bg_glass_card_pink;
            case CLEAR:
                return R.drawable.bg_glass_card_clear;
            case WHITE:
                return R.drawable.bg_glass_card_white;
            case CLASSIC:
            default:
                return R.drawable.bg_glass_card_classic;
        }
    }

    // ==================== Aplicación Visual del Skin ====================

    /**
     * V16.2: Aplica el skin seleccionado a todos los elementos de la interfaz.
     * Migrado desde MainActivity.applySkin().
     */
    public void applySkin(Skin skin) {
        if (mActivity == null) return;
        // CLEAR desactivado por ahora: tratar como CLASSIC
        if (skin == Skin.CLEAR) skin = Skin.CLASSIC;
        if (this.mCurrentSkin == skin) {
            // V2.5: Ahora que NightModeManager usa guardu de estado en sus tintes, 
            // ya no es necesario forzar el refresco del skin completo cada polling.
            return;
        }

        this.mCurrentSkin = skin;
        int drawableId = getSkinDrawableId();
        
        // Modo claro (skin CLEAR): además del glass-card, forzamos el fondo real de la ventana
        // para que la UI no quede sobre negro por el theme base.
        try {
            int bgColor;
            if (skin == Skin.CLEAR) {
                bgColor = android.graphics.Color.WHITE;
            } else if (skin == Skin.DAY_MODE) {
                // Modo Día: beige suave (@color/day_mode_background)
                bgColor = ContextCompat.getColor(mActivity, R.color.day_mode_background);
            } else {
                bgColor = mActivity.getResources().getColor(R.color.black_background, null);
            }
            mActivity.getWindow().getDecorView().setBackgroundColor(bgColor);
        } catch (Exception ignored) {}

        // Detectar layout activo
        boolean isLayoutV3 = mLayoutPrefs != null && mLayoutPrefs.getBoolean("pref_layout_v3", false);
        boolean isSimpleLayout = mLayoutPrefs != null && mLayoutPrefs.getBoolean("pref_layout_simple", false);
        // Layout simple: Modo Día no altera botones (se mantiene comportamiento original).
        if (isSimpleLayout && skin == Skin.DAY_MODE) {
            skin = Skin.CLASSIC;
            this.mCurrentSkin = skin;
            drawableId = getSkinDrawableId();
        }

        // V20.4: Unified skin application for all layouts (V2, V3, Simple)
        // This ensures all boxes (Frequency, RDS, etc.) match the favorite boxes' transparency.
        int[] viewIds = {
                R.id.boxFrequency, R.id.boxIconsTopLayout2, 
                R.id.btnSeekUp, R.id.btnSeekDown,
                R.id.btnFavPrev, R.id.btnFavNext,
                R.id.tvRdsName, R.id.tvRdsInfo,
                R.id.btnBand, R.id.btnAutoScan, R.id.boxAutoScan,
                R.id.boxLogo, R.id.containerBand, R.id.containerRds, R.id.bottomControls,
                R.id.btnLocDx, R.id.btnMute, R.id.btnSettings, R.id.btnGps,
                R.id.btnExtra1, R.id.btnExtra2, R.id.btnPowerOff
        };

        if (isLayoutV3 && !isSimpleLayout) {
            // Layout V3 (no Simple aunque pref_layout_v3 quedara true por import):
            // 1. Quitar los bordes a todos (excepto Frequency y Fav) -> No les aplicamos el background.
            //    En el XML ya tienen ?attr/selectableItemBackgroundBorderless. Así que los restauramos o saltamos.
            
            // Le forzamos el glass card neutro a boxFrequency para que tenga borde pero NO tome el color del skin activo.
            View freqBox = mActivity.findViewById(R.id.boxFrequency);
            if (freqBox != null) {
                int pL = freqBox.getPaddingLeft(), pT = freqBox.getPaddingTop();
                int pR = freqBox.getPaddingRight(), pB = freqBox.getPaddingBottom();
                freqBox.setBackgroundResource(skin == Skin.DAY_MODE
                        ? R.drawable.bg_glass_card_day
                        : R.drawable.bg_glass_card_classic);
                freqBox.setPadding(pL, pT, pR, pB);
            }
            
            // Para el resto de views genéricas, removemos el fondo (o restauramos algo básico si se requiere), 
            // pero lo más seguro es resetearlos a un background estandar borrando el color card.
            // Para no sobrecomplicar, simplemente reestablecemos su fondo a transparente
            // o a un recurso seleccionable para botones.
            android.util.TypedValue outValue = new android.util.TypedValue();
            mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true);
            for (int id : viewIds) {
                if (id == R.id.boxFrequency) continue;
                View v = mActivity.findViewById(id);
                if (v != null && v instanceof android.widget.ImageButton || id == R.id.ivDataActivity) {
                    v.setBackgroundResource(outValue.resourceId);
                } else if (v != null) {
                    // Contenedores genéricos, sin borde
                    v.setBackgroundResource(android.R.color.transparent);
                }
            }
        } else if (isSimpleLayout) {
            // Layout Simple: Sin bordes de skin interactivos, fondo transparente
            android.util.TypedValue outValue = new android.util.TypedValue();
            mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true);
            
            for (int id : viewIds) {
                if (id == R.id.boxFrequency) continue; 
                View v = mActivity.findViewById(id);
                if (v != null && v instanceof android.widget.ImageButton) {
                    v.setBackgroundResource(outValue.resourceId);
                } else if (v != null) {
                    v.setBackgroundResource(android.R.color.transparent);
                }
            }
        } else {
            // Comportamiento V2 normal: aplica el skin entero a todos los views.
            // Layout 2: el cristal del autoscan va en boxAutoScan; el icono (btnAutoScan) no debe llevar el drawable
            // para que la animación de giro no rote el recuadro.
            for (int id : viewIds) {
                if (id == R.id.boxAutoScan) {
                    View box = mActivity.findViewById(R.id.boxAutoScan);
                    if (box != null) continue;
                }
                View v;
                if (id == R.id.btnAutoScan) {
                    View box = mActivity.findViewById(R.id.boxAutoScan);
                    v = box != null ? box : mActivity.findViewById(R.id.btnAutoScan);
                } else {
                    v = mActivity.findViewById(id);
                }
                if (v != null) {
                    int pL = v.getPaddingLeft();
                    int pT = v.getPaddingTop();
                    int pR = v.getPaddingRight();
                    int pB = v.getPaddingBottom();
                    v.setBackgroundResource(drawableId);
                    v.setPadding(pL, pT, pR, pB);
                }
            }
        }

        // Aplicar a Presets P1-P18 (el layout activo define cuántos existen realmente)
        for (int i = 1; i <= 18; i++) {
            int id = mActivity.getResources().getIdentifier("cardP" + i, "id", mActivity.getPackageName());
            View v = mActivity.findViewById(id);
            if (v != null) {
                if (isSimpleLayout) {
                    // En Simple Layout los presets no tienen el recuadro colorido
                    android.util.TypedValue outValue = new android.util.TypedValue();
                    mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
                    v.setBackgroundResource(outValue.resourceId);
                } else {
                    v.setBackgroundResource(drawableId);
                }
            }
        }

        // V2.5: Notificación eliminada. MainActivity ahora aplica Night Mode secuencialmente en su wrapper applySkin().
        /*
        if (mListener != null) {
            mListener.onSkinApplied(skin);
        }
        */
    }
}
