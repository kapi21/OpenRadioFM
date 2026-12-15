import sys
from PIL import Image, ImageDraw, ImageFont
ORANGE=(255,140,0,255); WHITE=(242,242,242,255); TICK=(138,138,138,255); TILE=(20,20,20,255)
SS=4
# Tamaño del dial en la baldosa: 1.0 = boceto (63 %); 1.4 = 88 %, el máximo que cabe en la zona segura adaptativa (66 de 72 dp)
ESCALA=1.4

def dial(d, cx, cy, u, mono=None):
    """Dibuja el dial (O + escala + aguja). u = lado de la baldosa de referencia (135 en el boceto)."""
    k=u/135.0
    w=lambda v: v*k
    ring=mono or WHITE; tick=mono or TICK; needle=mono or ORANGE
    r=w(38); sw=w(9)
    d.ellipse([cx-r-sw/2, cy-r-sw/2, cx+r+sw/2, cy+r+sw/2], fill=ring)
    ri=r-sw/2
    d.ellipse([cx-ri, cy-ri, cx+ri, cy+ri], fill=(0,0,0,0) if mono else None)
    for x,h in [(44,13),(52,9),(60,13),(83,9),(91,13)]:
        X=cx+w(x-67.5); tw=w(3)
        d.rounded_rectangle([X-tw/2, cy-w(h/2), X+tw/2, cy+w(h/2)], radius=tw/2, fill=tick)
    nx=cx+w(73-67.5); nw=w(6.5)
    d.rounded_rectangle([nx-nw/2, cy-w(30), nx+nw/2, cy+w(30)], radius=nw/2, fill=needle)

def layer(size):
    return Image.new('RGBA',(size*SS,size*SS),(0,0,0,0))

def tile_icon(size, round_=False):
    S=size*SS; im=layer(size); d=ImageDraw.Draw(im)
    if round_: d.ellipse([0,0,S-1,S-1], fill=TILE)
    else: d.rounded_rectangle([0,0,S-1,S-1], radius=S*0.22, fill=TILE)
    # agujero del anillo: se pinta con el color de la baldosa
    draw_dial_on(d, S/2, S/2, S, TILE)
    return im.resize((size,size), Image.LANCZOS)

def draw_dial_on(d, cx, cy, u, hole):
    k=u/135.0*ESCALA; r=38*k; sw=9*k; ri=r-sw/2
    d.ellipse([cx-r-sw/2, cy-r-sw/2, cx+r+sw/2, cy+r+sw/2], fill=WHITE)
    d.ellipse([cx-ri, cy-ri, cx+ri, cy+ri], fill=hole)
    for x,h in [(44,13),(52,9),(60,13),(83,9),(91,13)]:
        X=cx+(x-67.5)*k; tw=3*k
        d.rounded_rectangle([X-tw/2, cy-h/2*k, X+tw/2, cy+h/2*k], radius=tw/2, fill=TICK)
    nx=cx+5.5*k; nw=6.5*k
    d.rounded_rectangle([nx-nw/2, cy-30*k, nx+nw/2, cy+30*k], radius=nw/2, fill=ORANGE)

def adaptive_fg(size):
    # 108dp de lienzo; el dial ocupa la zona segura (66dp): baldosa de referencia = 0.62*lienzo
    S=size*SS; im=layer(size); d=ImageDraw.Draw(im)
    draw_dial_on(d, S/2, S/2, S*72/108, TILE)
    return im.resize((size,size), Image.LANCZOS)

def notif(size):
    # silueta blanca: anillo + aguja (sin marcas grises), transparente
    S=size*SS; im=layer(size); d=ImageDraw.Draw(im)
    u=S*1.25; k=u/135.0; cx=cy=S/2; r=38*k; sw=11*k; ri=r-sw/2
    d.ellipse([cx-r-sw/2, cy-r-sw/2, cx+r+sw/2, cy+r+sw/2], fill=(255,255,255,255))
    d.ellipse([cx-ri, cy-ri, cx+ri, cy+ri], fill=(0,0,0,0))
    nx=cx+5.5*k; nw=8*k
    d.rounded_rectangle([nx-nw/2, cy-30*k, nx+nw/2, cy+30*k], radius=nw/2, fill=(255,255,255,255))
    for x,h in [(46,14),(56,9),(86,14)]:
        X=cx+(x-67.5)*k; tw=5.5*k
        d.rounded_rectangle([X-tw/2, cy-h/2*k, X+tw/2, cy+h/2*k], radius=tw/2, fill=(255,255,255,255))
    return im.resize((size,size), Image.LANCZOS)

def lockup(h, dark=True):
    font_path='C:/Windows/Fonts/bahnschrift.ttf'
    f=ImageFont.truetype(font_path, int(h*0.46*SS))
    try: f.set_variation_by_name('SemiBold')
    except Exception: pass
    icon=tile_icon(h)
    txt1='OpenRadio'; txt2='FM'
    tmp=ImageDraw.Draw(Image.new('RGBA',(10,10)))
    w1=tmp.textlength(txt1,font=f); w2=tmp.textlength(txt2,font=f)
    pad=int(h*0.28*SS); W=int(h*SS+pad+w1+w2+pad*0.3)
    im=Image.new('RGBA',(W,h*SS),(0,0,0,0)); d=ImageDraw.Draw(im)
    im.paste(icon.resize((h*SS,h*SS),Image.LANCZOS),(0,0))
    col=WHITE if dark else (20,20,20,255)
    y=h*SS/2
    d.text((h*SS+pad,y),txt1,font=f,fill=col,anchor='lm')
    d.text((h*SS+pad+w1,y),txt2,font=f,fill=ORANGE,anchor='lm')
    return im.resize((W//SS,h),Image.LANCZOS)

if __name__=='__main__':
    res=sys.argv[1]; br=sys.argv[2]
    tile_icon(512).save(res+'/drawable-nodpi-v4/ic_launcher.png',optimize=True)
    tile_icon(512,True).save(res+'/drawable-nodpi-v4/ic_launcher_round.png',optimize=True)
    tile_icon(432).save(res+'/drawable-nodpi/ic_app_logo.png',optimize=True)
    for q,leg,fg,nt in [('mdpi',48,108,24),('hdpi',72,162,36),('xhdpi',96,216,48),('xxhdpi',144,324,72),('xxxhdpi',192,432,96)]:
        tile_icon(leg).save(f'{res}/mipmap-{q}/ic_launcher.png',optimize=True)
        tile_icon(leg,True).save(f'{res}/mipmap-{q}/ic_launcher_round.png',optimize=True)
        fgi=adaptive_fg(fg)
        fgi.save(f'{res}/mipmap-{q}/ic_launcher_foreground.png',optimize=True)
        fgi.save(f'{res}/mipmap-{q}/ic_launcher_round_foreground.png',optimize=True)
        import os; os.makedirs(f'{res}/drawable-{q}',exist_ok=True)
        notif(nt).save(f'{res}/drawable-{q}/ic_stat_openradio.png',optimize=True)
    tile_icon(1024).save(br+'/openradiofm_icono_1024.png',optimize=True)
    tile_icon(512).save(br+'/openradiofm_icono_512.png',optimize=True)
    lockup(160).save(br+'/openradiofm_logo_oscuro.png',optimize=True)
    lockup(160,False).save(br+'/openradiofm_logo_claro.png',optimize=True)
    print('ok')
