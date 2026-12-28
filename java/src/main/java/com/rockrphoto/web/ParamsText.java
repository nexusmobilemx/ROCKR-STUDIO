package com.rockrphoto.web;

import com.rockrphoto.rockrstudio.core.Params;

/** Lee y escribe Params como texto "clave=valor;" (generado desde Params.java). */
final class ParamsText {
    private ParamsText() {}

    static void apply(Params p, String s) {
        if (s == null) return;
        int i = 0, n = s.length();
        while (i < n) {
            int e = s.indexOf(';', i); if (e < 0) e = n;
            int q = s.indexOf('=', i);
            if (q > i && q < e) set(p, s.substring(i, q), s.substring(q + 1, e));
            i = e + 1;
        }
    }

    static void set(Params p, String k, String v) {
        try {
            switch (k) {
            case "look": p.look = Integer.parseInt(v); break;
            case "lookAmount": p.lookAmount = Float.parseFloat(v); break;
            case "orangeHue": p.orangeHue = Float.parseFloat(v); break;
            case "orangeWidth": p.orangeWidth = Float.parseFloat(v); break;
            case "exposure": p.exposure = Float.parseFloat(v); break;
            case "contrast": p.contrast = Float.parseFloat(v); break;
            case "highlights": p.highlights = Float.parseFloat(v); break;
            case "shadows": p.shadows = Float.parseFloat(v); break;
            case "whites": p.whites = Float.parseFloat(v); break;
            case "blacks": p.blacks = Float.parseFloat(v); break;
            case "temperature": p.temperature = Float.parseFloat(v); break;
            case "tint": p.tint = Float.parseFloat(v); break;
            case "vibrance": p.vibrance = Float.parseFloat(v); break;
            case "saturation": p.saturation = Float.parseFloat(v); break;
            case "clarity": p.clarity = Float.parseFloat(v); break;
            case "sharpen": p.sharpen = Float.parseFloat(v); break;
            case "noise": p.noise = Float.parseFloat(v); break;
            case "vignette": p.vignette = Float.parseFloat(v); break;
            case "matte": p.matte = Float.parseFloat(v); break;
            case "grainAmount": p.grainAmount = Float.parseFloat(v); break;
            case "grainSize": p.grainSize = Float.parseFloat(v); break;
            case "grainRough": p.grainRough = Float.parseFloat(v); break;
            case "texture": p.texture = Integer.parseInt(v); break;
            case "textureAmount": p.textureAmount = Float.parseFloat(v); break;
            case "bars": p.bars = Integer.parseInt(v); break;
            case "vigCx": p.vigCx = Float.parseFloat(v); break;
            case "vigCy": p.vigCy = Float.parseFloat(v); break;
            case "vigSize": p.vigSize = Float.parseFloat(v); break;
            case "vigRatio": p.vigRatio = Float.parseFloat(v); break;
            case "vigFeather": p.vigFeather = Float.parseFloat(v); break;
            case "vigShape": p.vigShape = Integer.parseInt(v); break;
            case "vigAngle": p.vigAngle = Float.parseFloat(v); break;
            case "hpAmount": p.hpAmount = Float.parseFloat(v); break;
            case "hpRadius": p.hpRadius = Float.parseFloat(v); break;
            case "hpStrong": p.hpStrong = "1".equals(v) || "true".equals(v); break;
            case "hpSubject": p.hpSubject = "1".equals(v) || "true".equals(v); break;
            case "subFeather": p.subFeather = Float.parseFloat(v); break;
            case "subEdge": p.subEdge = Float.parseFloat(v); break;
            case "rot90": p.rot90 = Integer.parseInt(v); break;
            case "straighten": p.straighten = Float.parseFloat(v); break;
            case "aspect": p.aspect = Integer.parseInt(v); break;
            case "aspectLandscape": p.aspectLandscape = "1".equals(v) || "true".equals(v); break;
            case "cropL": p.cropL = Float.parseFloat(v); break;
            case "cropT": p.cropT = Float.parseFloat(v); break;
            case "cropR": p.cropR = Float.parseFloat(v); break;
            case "cropB": p.cropB = Float.parseFloat(v); break;
            case "dxOn": p.dxOn = "1".equals(v) || "true".equals(v); break;
            case "dxBlend": p.dxBlend = Integer.parseInt(v); break;
            case "dxOpacity": p.dxOpacity = Float.parseFloat(v); break;
            case "dxInside": p.dxInside = "1".equals(v) || "true".equals(v); break;
            case "dxCx": p.dxCx = Float.parseFloat(v); break;
            case "dxCy": p.dxCy = Float.parseFloat(v); break;
            case "dxScale": p.dxScale = Float.parseFloat(v); break;
            case "dxAngle": p.dxAngle = Float.parseFloat(v); break;
            case "dxZ": p.dxZ = Integer.parseInt(v); break;
            case "dxMore": more(p, v); break;
            case "cvCx": p.cvCx = Float.parseFloat(v); break;
            case "cvCy": p.cvCy = Float.parseFloat(v); break;
            case "cvScale": p.cvScale = Float.parseFloat(v); break;
            case "cvAngle": p.cvAngle = Float.parseFloat(v); break;
            case "perPhoto": p.perPhoto = "1".equals(v) || "true".equals(v); break;
            case "layerSel": p.layerSel = Integer.parseInt(v); break;
            case "adjGlobal": p.adjGlobal = dec(v); break;
            case "adjBase": p.adjBase = dec(v); break;
            case "adjDx": p.adjDx = dec(v); break;
            case "glow": p.glow = Float.parseFloat(v); break;
            case "glowSize": p.glowSize = Float.parseFloat(v); break;
            case "halation": p.halation = Float.parseFloat(v); break;
            case "stars": p.stars = Float.parseFloat(v); break;
            case "starLength": p.starLength = Float.parseFloat(v); break;
            case "starPoints": p.starPoints = Integer.parseInt(v); break;
            case "flare": p.flare = Float.parseFloat(v); break;
            case "flareX": p.flareX = Float.parseFloat(v); break;
            case "flareY": p.flareY = Float.parseFloat(v); break;
            case "flareColor": p.flareColor = Integer.parseInt(v); break;
            case "motion": p.motion = Float.parseFloat(v); break;
            case "motionType": p.motionType = Integer.parseInt(v); break;
            case "motionAngle": p.motionAngle = Float.parseFloat(v); break;
            case "motionCx": p.motionCx = Float.parseFloat(v); break;
            case "motionCy": p.motionCy = Float.parseFloat(v); break;
            case "motionSubject": p.motionSubject = "1".equals(v) || "true".equals(v); break;
            case "fxProtect": p.fxProtect = Integer.parseInt(v); break;
            case "rgbSplit": p.rgbSplit = Float.parseFloat(v); break;
            case "leak": p.leak = Float.parseFloat(v); break;
            case "leakStyle": p.leakStyle = Integer.parseInt(v); break;
            case "haze": p.haze = Float.parseFloat(v); break;
            case "hazeColor": p.hazeColor = Integer.parseInt(v); break;
            case "subject.exposure": p.subject.exposure = Float.parseFloat(v); break;
            case "subject.contrast": p.subject.contrast = Float.parseFloat(v); break;
            case "subject.saturation": p.subject.saturation = Float.parseFloat(v); break;
            case "subject.temperature": p.subject.temperature = Float.parseFloat(v); break;
            case "subject.blur": p.subject.blur = Float.parseFloat(v); break;
            case "background.exposure": p.background.exposure = Float.parseFloat(v); break;
            case "background.contrast": p.background.contrast = Float.parseFloat(v); break;
            case "background.saturation": p.background.saturation = Float.parseFloat(v); break;
            case "background.temperature": p.background.temperature = Float.parseFloat(v); break;
            case "background.blur": p.background.blur = Float.parseFloat(v); break;
                default: break;
            }
        } catch (NumberFormatException ignored) { }
    }

    static String text(Params p) {
        StringBuilder b = new StringBuilder();
        b.append("look=").append(p.look).append(';');
        b.append("lookAmount=").append(p.lookAmount).append(';');
        b.append("orangeHue=").append(p.orangeHue).append(';');
        b.append("orangeWidth=").append(p.orangeWidth).append(';');
        b.append("exposure=").append(p.exposure).append(';');
        b.append("contrast=").append(p.contrast).append(';');
        b.append("highlights=").append(p.highlights).append(';');
        b.append("shadows=").append(p.shadows).append(';');
        b.append("whites=").append(p.whites).append(';');
        b.append("blacks=").append(p.blacks).append(';');
        b.append("temperature=").append(p.temperature).append(';');
        b.append("tint=").append(p.tint).append(';');
        b.append("vibrance=").append(p.vibrance).append(';');
        b.append("saturation=").append(p.saturation).append(';');
        b.append("clarity=").append(p.clarity).append(';');
        b.append("sharpen=").append(p.sharpen).append(';');
        b.append("noise=").append(p.noise).append(';');
        b.append("vignette=").append(p.vignette).append(';');
        b.append("matte=").append(p.matte).append(';');
        b.append("grainAmount=").append(p.grainAmount).append(';');
        b.append("grainSize=").append(p.grainSize).append(';');
        b.append("grainRough=").append(p.grainRough).append(';');
        b.append("texture=").append(p.texture).append(';');
        b.append("textureAmount=").append(p.textureAmount).append(';');
        b.append("bars=").append(p.bars).append(';');
        b.append("vigCx=").append(p.vigCx).append(';');
        b.append("vigCy=").append(p.vigCy).append(';');
        b.append("vigSize=").append(p.vigSize).append(';');
        b.append("vigRatio=").append(p.vigRatio).append(';');
        b.append("vigFeather=").append(p.vigFeather).append(';');
        b.append("vigShape=").append(p.vigShape).append(';');
        b.append("vigAngle=").append(p.vigAngle).append(';');
        b.append("hpAmount=").append(p.hpAmount).append(';');
        b.append("hpRadius=").append(p.hpRadius).append(';');
        b.append("hpStrong=").append(p.hpStrong ? 1 : 0).append(';');
        b.append("hpSubject=").append(p.hpSubject ? 1 : 0).append(';');
        b.append("subFeather=").append(p.subFeather).append(';');
        b.append("subEdge=").append(p.subEdge).append(';');
        b.append("rot90=").append(p.rot90).append(';');
        b.append("straighten=").append(p.straighten).append(';');
        b.append("aspect=").append(p.aspect).append(';');
        b.append("aspectLandscape=").append(p.aspectLandscape ? 1 : 0).append(';');
        b.append("cropL=").append(p.cropL).append(';');
        b.append("cropT=").append(p.cropT).append(';');
        b.append("cropR=").append(p.cropR).append(';');
        b.append("cropB=").append(p.cropB).append(';');
        b.append("dxOn=").append(p.dxOn ? 1 : 0).append(';');
        b.append("dxBlend=").append(p.dxBlend).append(';');
        b.append("dxOpacity=").append(p.dxOpacity).append(';');
        b.append("dxInside=").append(p.dxInside ? 1 : 0).append(';');
        b.append("dxCx=").append(p.dxCx).append(';');
        b.append("dxCy=").append(p.dxCy).append(';');
        b.append("dxScale=").append(p.dxScale).append(';');
        b.append("dxAngle=").append(p.dxAngle).append(';');
        b.append("dxZ=").append(p.dxZ).append(';');
        if (!p.dxMore.isEmpty()) {
            b.append("dxMore=");
            for (int i = 0; i < p.dxMore.size(); i++) {
                Params.Dx d = p.dxMore.get(i);
                if (i > 0) b.append('|');
                b.append(d.on ? 1 : 0).append(',').append(d.blend).append(',').append(d.opacity).append(',').append(d.inside ? 1 : 0)
                    .append(',').append(d.cx).append(',').append(d.cy).append(',').append(d.scale).append(',').append(d.angle).append(',').append(d.z)
                    .append(',').append(enc(d.adj));
            }
            b.append(';');
        }
        b.append("cvCx=").append(p.cvCx).append(';');
        b.append("cvCy=").append(p.cvCy).append(';');
        b.append("cvScale=").append(p.cvScale).append(';');
        b.append("cvAngle=").append(p.cvAngle).append(';');
        b.append("perPhoto=").append(p.perPhoto ? 1 : 0).append(';');
        b.append("layerSel=").append(p.layerSel).append(';');
        if (p.adjGlobal != null) b.append("adjGlobal=").append(enc(p.adjGlobal)).append(';');
        if (p.adjBase != null) b.append("adjBase=").append(enc(p.adjBase)).append(';');
        if (p.adjDx != null) b.append("adjDx=").append(enc(p.adjDx)).append(';');
        b.append("glow=").append(p.glow).append(';');
        b.append("glowSize=").append(p.glowSize).append(';');
        b.append("halation=").append(p.halation).append(';');
        b.append("stars=").append(p.stars).append(';');
        b.append("starLength=").append(p.starLength).append(';');
        b.append("starPoints=").append(p.starPoints).append(';');
        b.append("flare=").append(p.flare).append(';');
        b.append("flareX=").append(p.flareX).append(';');
        b.append("flareY=").append(p.flareY).append(';');
        b.append("flareColor=").append(p.flareColor).append(';');
        b.append("motion=").append(p.motion).append(';');
        b.append("motionType=").append(p.motionType).append(';');
        b.append("motionAngle=").append(p.motionAngle).append(';');
        b.append("motionCx=").append(p.motionCx).append(';');
        b.append("motionCy=").append(p.motionCy).append(';');
        b.append("motionSubject=").append(p.motionSubject ? 1 : 0).append(';');
        b.append("fxProtect=").append(p.fxProtect).append(';');
        b.append("rgbSplit=").append(p.rgbSplit).append(';');
        b.append("leak=").append(p.leak).append(';');
        b.append("leakStyle=").append(p.leakStyle).append(';');
        b.append("haze=").append(p.haze).append(';');
        b.append("hazeColor=").append(p.hazeColor).append(';');
        b.append("subject.exposure=").append(p.subject.exposure).append(';');
        b.append("subject.contrast=").append(p.subject.contrast).append(';');
        b.append("subject.saturation=").append(p.subject.saturation).append(';');
        b.append("subject.temperature=").append(p.subject.temperature).append(';');
        b.append("subject.blur=").append(p.subject.blur).append(';');
        b.append("background.exposure=").append(p.background.exposure).append(';');
        b.append("background.contrast=").append(p.background.contrast).append(';');
        b.append("background.saturation=").append(p.background.saturation).append(';');
        b.append("background.temperature=").append(p.background.temperature).append(';');
        b.append("background.blur=").append(p.background.blur).append(';');
        return b.toString();
    }

    /** Las otras capas de doble exposición: "on,fusión,opacidad,dentro,cx,cy,escala,giro,z|…" */
    static void more(Params p, String v) {
        p.dxMore.clear();
        int i = 0, n = v.length();
        while (i < n) {
            int e = v.indexOf('|', i); if (e < 0) e = n;
            String[] f = new String[10]; int k = 0, st = i;
            for (int j = i; j <= e && k < 10; j++) if (j == e || v.charAt(j) == ',') { f[k++] = v.substring(st, j); st = j + 1; }
            if (k >= 9) {
                try {
                    Params.Dx d = new Params.Dx();
                    d.on = "1".equals(f[0]); d.blend = Integer.parseInt(f[1]); d.opacity = Float.parseFloat(f[2]); d.inside = "1".equals(f[3]);
                    d.cx = Float.parseFloat(f[4]); d.cy = Float.parseFloat(f[5]); d.scale = Float.parseFloat(f[6]); d.angle = Float.parseFloat(f[7]);
                    d.z = Integer.parseInt(f[8]);
                    if (k == 10) d.adj = dec(f[9]);
                    p.dxMore.add(d);
                } catch (RuntimeException ignored) { }
            }
            i = e + 1;
        }
    }

    /** Ajustes anidados (de una foto) dentro del texto: ';' → '~' y '=' → '^'. Vacío = sin ajustes. */
    static String enc(Params a) { return a == null ? "" : text(a).replace(';', '~').replace('=', '^'); }

    static Params dec(String v) {
        if (v == null || v.isEmpty()) return null;
        Params a = new Params();
        apply(a, v.replace('~', ';').replace('^', '='));
        return a;
    }
}
