package se.wiklund.bolton;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Bolton Analys 1.0
 * Mät tandbredder på ocklusala foton av tandbågar/modeller och beräkna
 * Boltons anteriora kvot (77,2 ± 1,65) och totala kvot (91,3 ± 1,91).
 *
 * Kalibrering: användaren anger verklig bredd (mm) för en framtand och en
 * första molar (6:a) i respektive käke. Skalan (mm/pixel) interpoleras
 * längs tandbågen mellan dessa två referenser för att kompensera för
 * perspektivförvrängning mellan front och sidopartier.
 */
public class MainActivity extends Activity {

    // ---------- Datamodell ----------
    static class Jaw {
        boolean upper;
        Bitmap image;
        int[] teeth;                 // FDI i mätordning
        double[] px = new double[12]; // uppmätt pixelbredd per tand, 0 = ej mätt
        float[][] pts = new float[12][4]; // x1,y1,x2,y2 i bildkoordinater (0..1)
        double refIncisorMm = 0;     // känd bredd framtand (11 resp. 41)
        double refMolarMm = 0;       // känd bredd 6:a (16 resp. 46)
        boolean done = false;
        Jaw(boolean upper) {
            this.upper = upper;
            teeth = upper ? new int[]{16,15,14,13,12,11,21,22,23,24,25,26}
                          : new int[]{46,45,44,43,42,41,31,32,33,34,35,36};
        }
        String name() { return upper ? "Överkäke" : "Underkäke"; }
        int idxOf(int fdi) { for (int i=0;i<12;i++) if (teeth[i]==fdi) return i; return -1; }
        /** Skala mm/px för tand i, interpolerad mellan 6:a (i=0) och framtand (i=5). */
        double scaleAt(int i) {
            double sMolar = refMolarMm / px[0];
            double sInc = refIncisorMm / px[5];
            // avstånd längs bågen från närmaste 6:a: 0..5, sedan speglat
            int d = i <= 5 ? i : 11 - i;          // 0 vid 6:a, 5 vid mittlinjen
            double t = d / 5.0;
            return sMolar + (sInc - sMolar) * t;
        }
        double widthMm(int i) {
            if (i == 0) return refMolarMm;
            if (i == 5) return refIncisorMm;
            return px[i] * scaleAt(i);
        }
        double sumAnterior() { double s=0; for (int i=3;i<=8;i++) s+=widthMm(i); return s; }
        double sumTotal() { double s=0; for (int i=0;i<12;i++) s+=widthMm(i); return s; }
        boolean complete() {
            if (refIncisorMm<=0 || refMolarMm<=0) return false;
            for (int i=0;i<12;i++) if (px[i]<=0) return false;
            return true;
        }
    }

    Jaw upper = new Jaw(true), lower = new Jaw(false);
    Jaw current;            // käke som mäts
    int measureIdx = 0;     // aktuell tand i mätordningen
    float tapX = -1, tapY = -1; // första tryckpunkten (0..1)

    LinearLayout root;
    TextView title, status;
    MeasureView measureView;
    EditText refIncField, refMolarField;

    static final int REQ_CAMERA = 1, REQ_GALLERY = 2;
    boolean pendingUpper;   // vilken käke bilden ska till (om känd i förväg)
    boolean pendingKnown;   // false = appen gissar käke automatiskt

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(28), dp(16), dp(16));
        sv.addView(root);
        setContentView(sv);
        showHome();
    }

    int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density); }

    TextView tv(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size);
        t.setTextColor(Color.rgb(20,30,35));
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }
    Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextSize(16);
        b.setMinHeight(dp(52));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(p);
        return b;
    }

    // ---------- Hemskärm ----------
    void showHome() {
        root.removeAllViews();
        root.addView(tv("Bolton Analys", 26, true));
        root.addView(tv("Fotografera eller ladda upp en bild av tandbågen/modellen från ocklusalplanet. "
            + "Appen gissar vilken käke det är, du bekräftar, anger verklig bredd på en framtand och en 6:a, "
            + "och markerar sedan varje tands mesial- och distalyta med två tryck.", 15, false));

        root.addView(jawCard(upper));
        root.addView(jawCard(lower));

        root.addView(btn("📷  Ta bild (appen känner igen käken)", v -> startImage(true, false)));
        root.addView(btn("🖼  Ladda upp bild (appen känner igen käken)", v -> startImage(false, false)));

        if (upper.complete() && lower.complete()) {
            root.addView(btn("Visa Bolton-resultat", v -> showResult()));
        } else {
            root.addView(tv("Resultatet visas när båda käkarna är uppmätta.", 14, false));
        }
        root.addView(tv("Version " + versionName() + " · All beräkning sker lokalt på telefonen. "
            + "Resultatet är ett hjälpmedel och ersätter inte klinisk bedömning.", 12, false));
    }

    View jawCard(Jaw j) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(Color.rgb(232,244,245));
        c.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,-2);
        p.setMargins(0, dp(6), 0, dp(6)); c.setLayoutParams(p);
        String st = j.complete() ? "✓ Uppmätt — anterior summa " + fmt(j.sumAnterior())
                + " mm, total " + fmt(j.sumTotal()) + " mm"
            : (j.image != null ? "Bild finns, mätning ej klar" : "Ingen bild ännu");
        c.addView(tv(j.name(), 18, true));
        c.addView(tv(st, 14, false));
        LinearLayout row = new LinearLayout(this);
        Button cam = btn("Ta bild", v -> { pendingUpper = j.upper; startImage(true, true); });
        Button gal = btn("Ladda upp", v -> { pendingUpper = j.upper; startImage(false, true); });
        cam.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        gal.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        row.addView(cam); row.addView(gal);
        c.addView(row);
        if (j.image != null && !j.complete())
            c.addView(btn("Fortsätt mätning", v -> showMeasure(j)));
        return c;
    }

    String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(),0).versionName; }
        catch (Exception e) { return "1.0"; }
    }
    String fmt(double v) { return String.format(Locale.forLanguageTag("sv-SE"), "%.1f", v); }
    String fmt2(double v) { return String.format(Locale.forLanguageTag("sv-SE"), "%.2f", v); }

    // ---------- Bildhämtning ----------
    void startImage(boolean camera, boolean knownJaw) {
        pendingKnown = knownJaw;
        if (camera) {
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            try { startActivityForResult(i, REQ_CAMERA); }
            catch (Exception e) {
                Toast.makeText(this, "Ingen kameraapp hittades", Toast.LENGTH_LONG).show();
            }
        } else {
            Intent i = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            i.setType("image/*");
            startActivityForResult(i, REQ_GALLERY);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        Bitmap bmp = null;
        try {
            if (req == REQ_CAMERA && data.getExtras() != null)
                bmp = (Bitmap) data.getExtras().get("data");
            else if (req == REQ_GALLERY && data.getData() != null) {
                InputStream in = getContentResolver().openInputStream(data.getData());
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                bmp = BitmapFactory.decodeStream(in, null, o);
                if (in != null) in.close();
            }
        } catch (Exception e) { /* faller igenom till felmeddelande */ }
        if (bmp == null) {
            Toast.makeText(this, "Kunde inte läsa bilden", Toast.LENGTH_LONG).show();
            return;
        }
        boolean isUpper = pendingKnown ? pendingUpper : guessUpperJaw(bmp);
        Jaw j = isUpper ? upper : lower;
        // ny bild = börja om mätningen för den käken
        Jaw fresh = new Jaw(isUpper);
        fresh.image = bmp;
        if (isUpper) upper = fresh; else lower = fresh;
        showConfirmJaw(fresh, !pendingKnown);
    }

    /**
     * Enkel heuristik för käkigenkänning: på en ocklusal bild av överkäken
     * omsluter tandbågen gommen (rosa yta) och bågen öppnar sig nedåt i bilden
     * när fronttänderna är uppåt; underkäkens båge öppnar sig uppåt med
     * fronttänderna nedåt. Vi jämför ljusa tandpixlars tyngdpunkt i övre
     * respektive nedre halvan. Gissningen ska alltid bekräftas av användaren.
     */
    boolean guessUpperJaw(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int step = Math.max(1, Math.min(w,h)/120);
        double topBright = 0, botBright = 0, topPink = 0;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int c = bmp.getPixel(x, y);
                int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
                boolean bright = r > 170 && g > 160 && b > 140;      // tand/emalj
                boolean pink = r > 130 && r > g + 25 && r > b + 20;  // gom/slemhinna
                if (bright) { if (y < h/2) topBright++; else botBright++; }
                if (pink && y < h/2 && x > w/4 && x < 3*w/4) topPink++;
            }
        }
        // Fronttänder (mest emalj i en rad) uppåt + gom i övre mitten => överkäke
        return topBright >= botBright || topPink > 20;
    }

    void showConfirmJaw(Jaw j, boolean guessed) {
        root.removeAllViews();
        root.addView(tv(guessed ? "Appen tror att detta är: " + j.name()
                                : "Bild för: " + j.name(), 20, true));
        if (guessed) root.addView(tv("Kontrollera att det stämmer — byt annars käke nedan.", 14, false));
        MeasureView mv = new MeasureView(this, j, false);
        root.addView(mv);
        root.addView(btn("✓ Det är " + j.name().toLowerCase() + " — fortsätt", v -> showMeasure(j)));
        Jaw other = j.upper ? lower : upper;
        root.addView(btn("Det är i stället " + other.name().toLowerCase(), v -> {
            Jaw fresh = new Jaw(other.upper);
            fresh.image = j.image;
            if (other.upper) upper = fresh; else lower = fresh;
            // rensa den felaktiga käken om den bara hade denna bild
            if (j.upper) upper = new Jaw(true); else lower = new Jaw(false);
            showMeasure(fresh);
        }));
        root.addView(btn("Avbryt", v -> showHome()));
    }

    // ---------- Mätning ----------
    void showMeasure(Jaw j) {
        current = j;
        measureIdx = 0;
        while (measureIdx < 12 && j.px[measureIdx] > 0) measureIdx++;
        if (measureIdx >= 12) measureIdx = 11;
        tapX = tapY = -1;

        root.removeAllViews();
        root.addView(tv("Steg 2–3: " + j.name(), 22, true));
        root.addView(tv("Bilden är uppladdad ✓  Skriv in de kända tandbredderna nedan — appen tar sedan direkt fram bredden på alla tänder (" + (j.upper ? "16–26" : "46–36") + ") från bilden och presenterar Bolton-analysen.", 15, false));

        int incFdi = j.upper ? 11 : 41, molFdi = j.upper ? 16 : 46;
        root.addView(tv("Referensbredder (verklig bredd i mm, mätt med skjutmått på modellen):", 15, true));
        refIncField = numField("Framtand " + incFdi + " bredd (mm)", j.refIncisorMm);
        refMolarField = numField("6:a " + molFdi + " bredd (mm)", j.refMolarMm);
        root.addView(refIncField);
        root.addView(refMolarField);
        root.addView(btn("Beräkna tandbredder & Bolton-analys", v -> autoMeasure()));
root.addView(tv("Referenserna används som skala: framtanden kalibrerar fronten och 6:an kalibrerar sidopartiet, med interpolation längs tandbågen.", 13, false));

        status = tv("", 16, true);
        root.addView(status);
        measureView = new MeasureView(this, j, true);
        root.addView(measureView);
root.addView(tv("Bilden nedan är bara förhandsvisning. Om den automatiska mätningen inte hittar 12 tänder kan du markera manuellt: tryck på tandens mesialyta och sedan distalyta, tand för tand.", 13, false));

        LinearLayout row = new LinearLayout(this);
        Button undo = btn("Ångra tand", v -> {
            if (tapX >= 0) { tapX = tapY = -1; }
            else if (measureIdx > 0) { measureIdx--; current.px[measureIdx] = 0; }
            updateStatus(); measureView.invalidate();
        });
        Button skip = btn("Hoppa över", v -> {
            current.px[measureIdx] = 0; tapX = tapY = -1;
            if (measureIdx < 11) measureIdx++;
            updateStatus(); measureView.invalidate();
        });
        undo.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        skip.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        row.addView(undo); row.addView(skip);
        root.addView(row);

        root.addView(btn("Klar med " + j.name().toLowerCase(), v -> finishJaw()));
        root.addView(btn("Tillbaka utan att spara", v -> showHome()));
        updateStatus();
    }

    EditText numField(String hint, double val) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (val > 0) e.setText(String.valueOf(val));
        e.setTextSize(16);
        return e;
    }
    double parseNum(EditText e) {
        try { return Double.parseDouble(e.getText().toString().replace(',', '.')); }
        catch (Exception ex) { return 0; }
    }

    void updateStatus() {
        if (status == null || current == null) return;
        int measured = 0;
        for (double p : current.px) if (p > 0) measured++;
        String s = "Tand " + current.teeth[measureIdx] + "  (" + measured + "/12 mätta)";
        s += tapX >= 0 ? " — tryck på distalsidan" : " — tryck på mesialsidan";
        status.setText(s);
    }

    void onMeasureTap(float fx, float fy) {
        if (current == null) return;
        if (tapX < 0) { tapX = fx; tapY = fy; }
        else {
            double dx = (fx - tapX) * current.image.getWidth();
            double dy = (fy - tapY) * current.image.getHeight();
            current.px[measureIdx] = Math.hypot(dx, dy);
            current.pts[measureIdx] = new float[]{tapX, tapY, fx, fy};
            tapX = tapY = -1;
            if (measureIdx < 11) measureIdx++;
            else Toast.makeText(this, "Alla tänder mätta — tryck Klar", Toast.LENGTH_SHORT).show();
        }
        updateStatus();
        if (measureView != null) measureView.invalidate();
    }

    /**
     * Automatisk tandmätning från bilden.
     * Metod: segmentera ljusa tandpixlar och dela upp dem i sammanhängande
     * komponenter (en per tand, åtskilda av de mörka approximala gränserna).
     * En cirkel anpassas till tandcentroiderna; varje tands vinkelutbredning
     * runt cirkelcentrum × radien ger pixelbredden. Mm-skalan kommer sedan
     * från de kända referensbredderna (framtand + 6:a).
     * Returnerar true om exakt 12 tänder hittades.
     */
    // Förväntade tandbredder (mm) från Prakash & Chitra 2020 (PMC7787516), tabell 1.
    // Används som prior för att välja bästa segmentering och flagga orimliga bredder.
    static final double[] PRIOR_UPPER = {10.0,6.5,7.2,7.7,6.7,8.7,8.6,6.7,7.7,7.2,6.5,10.0};
    static final double[] PRIOR_LOWER = {11.2,6.9,7.1,6.8,6.0,5.4,5.3,6.1,6.9,7.1,6.9,11.2};

    boolean segmentTeeth(Jaw j) {
        // Prova flera trösklar/erosioner; välj den segmentering vars breddmönster
        // bäst matchar förväntade tandproportioner för käken.
        double[][] variants = {
            {150,75,0},{140,85,0},{165,65,0},{150,75,1},{140,85,1},{165,65,1},
            {130,95,1},{150,75,2},{180,55,0},{120,105,2}};
        double bestScore = -1; double[] bestPx = null; float[][] bestPts = null;
        for (double[] v : variants) {
            double score = segmentVariant(j, (int)v[0], (int)v[1], (int)v[2]);
            if (score > bestScore) {
                bestScore = score;
                bestPx = j.px.clone();
                bestPts = new float[12][];
                for (int i = 0; i < 12; i++) bestPts[i] = j.pts[i] == null ? null : j.pts[i].clone();
            }
        }
        if (bestScore < 0) return false;
        j.px = bestPx; j.pts = bestPts;
        return true;
    }

    double segmentVariant(Jaw j, int brightThr, int satThr, int erode) {
        Bitmap src = j.image;
        int maxDim = 700;
        float sc = Math.min(1f, (float) maxDim / Math.max(src.getWidth(), src.getHeight()));
        int w = Math.max(1, Math.round(src.getWidth() * sc));
        int h = Math.max(1, Math.round(src.getHeight() * sc));
        Bitmap bmp = Bitmap.createScaledBitmap(src, w, h, true);
        int[] pix = new int[w * h];
        bmp.getPixels(pix, 0, w, 0, 0, w, h);

        boolean[] mask = new boolean[w * h];
        int n = 0;
        for (int i = 0; i < w * h; i++) {
            int c = pix[i];
            int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            if (mx > brightThr && mx - mn < satThr) { mask[i] = true; n++; }
        }
        if (n < 500) return -1;
        for (int e = 0; e < erode; e++) { // erosion separerar sammanvuxna tänder
            boolean[] m2 = new boolean[w * h];
            for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                m2[i] = mask[i] && mask[i-1] && mask[i+1] && mask[i-w] && mask[i+w];
            }
            mask = m2;
        }

        // Sammanhängande komponenter (iterativ flood fill)
        int[] label = new int[w * h];
        java.util.Arrays.fill(label, -1);
        java.util.List<java.util.List<Integer>> comps = new java.util.ArrayList<>();
        int[] stack = new int[w * h];
        for (int i = 0; i < w * h; i++) {
            if (!mask[i] || label[i] >= 0) continue;
            java.util.List<Integer> comp = new java.util.ArrayList<>();
            int sp = 0; stack[sp++] = i; label[i] = comps.size();
            while (sp > 0) {
                int cur = stack[--sp];
                comp.add(cur);
                int x = cur % w, y = cur / w;
                int[][] nb = {{x+1,y},{x-1,y},{x,y+1},{x,y-1}};
                for (int[] q : nb) {
                    if (q[0] < 0 || q[0] >= w || q[1] < 0 || q[1] >= h) continue;
                    int ni = q[1] * w + q[0];
                    if (mask[ni] && label[ni] < 0) { label[ni] = comps.size(); stack[sp++] = ni; }
                }
            }
            comps.add(comp);
        }
        // Behåll de 12 största komponenterna (tänderna); småfläckar filtreras bort
        comps.sort((a, b) -> b.size() - a.size());
        if (comps.size() < 12) return -1;
        if (comps.get(11).size() < n * 0.01) return -1; // 12:e för liten = ej tand
        comps = new java.util.ArrayList<>(comps.subList(0, 12));

        double[][] cent = new double[12][2];
        for (int i = 0; i < 12; i++) {
            long sx = 0, sy = 0;
            for (int p : comps.get(i)) { sx += p % w; sy += p / w; }
            cent[i][0] = (double) sx / comps.get(i).size();
            cent[i][1] = (double) sy / comps.get(i).size();
        }
        // Algebraisk cirkelanpassning till centroiderna (minsta kvadrat)
        double[][] A = new double[3][3]; double[] bv = new double[3];
        for (int i = 0; i < 12; i++) {
            double[] row = {2 * cent[i][0], 2 * cent[i][1], 1};
            double rhs = cent[i][0]*cent[i][0] + cent[i][1]*cent[i][1];
            for (int a = 0; a < 3; a++) {
                bv[a] += row[a] * rhs;
                for (int b = 0; b < 3; b++) A[a][b] += row[a] * row[b];
            }
        }
        double[] sol = solve3(A, bv);
        if (sol == null) return -1;
        double cx = sol[0], cy = sol[1];
        double R = Math.sqrt(Math.max(1, sol[2] + cx*cx + cy*cy));

        // Sortera tänderna vinkelmässigt och rotera så att serien börjar
        // efter det största vinkelgapet (tandbågens öppning = vid molarerna)
        Integer[] order = new Integer[12];
        for (int i = 0; i < 12; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(
            Math.atan2(cent[a][1]-cy, cent[a][0]-cx),
            Math.atan2(cent[b][1]-cy, cent[b][0]-cx)));
        int gapIdx = 0; double gapMax = -1;
        for (int i = 0; i < 12; i++) {
            double a1 = Math.atan2(cent[order[i]][1]-cy, cent[order[i]][0]-cx);
            double a2 = Math.atan2(cent[order[(i+1)%12]][1]-cy, cent[order[(i+1)%12]][0]-cx);
            double gap = a2 - a1; if (gap < 0) gap += 2 * Math.PI;
            if (gap > gapMax) { gapMax = gap; gapIdx = i; }
        }
        for (int t = 0; t < 12; t++) {
            int ci = order[(gapIdx + 1 + t) % 12];
            double ca = Math.atan2(cent[ci][1]-cy, cent[ci][0]-cx);
            double aMin = 1e9, aMax = -1e9;
            for (int p : comps.get(ci)) {
                double a = Math.atan2(p / w - cy, p % w - cx);
                double d = a - ca;
                while (d > Math.PI) d -= 2 * Math.PI;
                while (d < -Math.PI) d += 2 * Math.PI;
                aMin = Math.min(aMin, d); aMax = Math.max(aMax, d);
            }
            j.px[t] = (aMax - aMin) * R / sc; // båglängd i originalbildens pixlar
            double a1 = ca + aMin, a2 = ca + aMax;
            j.pts[t] = new float[]{
                (float) ((cx + R * Math.cos(a1)) / sc / src.getWidth()),
                (float) ((cy + R * Math.sin(a1)) / sc / src.getHeight()),
                (float) ((cx + R * Math.cos(a2)) / sc / src.getWidth()),
                (float) ((cy + R * Math.sin(a2)) / sc / src.getHeight())};
        }
        // Poäng: hur väl breddmönstret (normaliserat) matchar käkens prior.
        // Båda orienteringarna provas (16->26 eller speglat).
        double[] prior = j.upper ? PRIOR_UPPER : PRIOR_LOWER;
        double best = -1;
        for (int flip = 0; flip < 2; flip++) {
            double err = 0, ps = 0, xs = 0;
            for (int i = 0; i < 12; i++) { ps += prior[i]; xs += j.px[flip == 0 ? i : 11 - i]; }
            if (xs <= 0) continue;
            for (int i = 0; i < 12; i++) {
                double expected = prior[i] / ps, actual = j.px[flip == 0 ? i : 11 - i] / xs;
                err += Math.abs(expected - actual) / expected;
            }
            best = Math.max(best, 1.0 / (1.0 + err));
        }
        return best;
    }

    double[] solve3(double[][] A, double[] b) {
        double[][] m = new double[3][4];
        for (int i = 0; i < 3; i++) { System.arraycopy(A[i], 0, m[i], 0, 3); m[i][3] = b[i]; }
        for (int col = 0; col < 3; col++) {
            int piv = col;
            for (int r = col + 1; r < 3; r++)
                if (Math.abs(m[r][col]) > Math.abs(m[piv][col])) piv = r;
            if (Math.abs(m[piv][col]) < 1e-9) return null;
            double[] tmp = m[col]; m[col] = m[piv]; m[piv] = tmp;
            for (int r = 0; r < 3; r++) {
                if (r == col) continue;
                double f = m[r][col] / m[col][col];
                for (int k = col; k < 4; k++) m[r][k] -= f * m[col][k];
            }
        }
        return new double[]{m[0][3]/m[0][0], m[1][3]/m[1][1], m[2][3]/m[2][2]};
    }

    void autoMeasure() {
        current.refIncisorMm = parseNum(refIncField);
        current.refMolarMm = parseNum(refMolarField);
        if (current.refIncisorMm <= 0 || current.refMolarMm <= 0) {
            Toast.makeText(this, "Fyll i bredd för framtand och 6:a först", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Mäter tänderna från bilden…", Toast.LENGTH_SHORT).show();
        boolean ok;
        try { ok = segmentTeeth(current); } catch (Exception e) { ok = false; }
        if (!ok) {
            Toast.makeText(this, "Kunde inte hitta 12 tänder automatiskt — markera manuellt nedan, "
                + "eller ta en ny bild rakt ovanifrån med hela tandbågen synlig",
                Toast.LENGTH_LONG).show();
            return;
        }
finishJaw(); // direkt till tandbredder + Bolton-analys
    }

    void finishJaw() {
        current.refIncisorMm = parseNum(refIncField);
        current.refMolarMm = parseNum(refMolarField);
        if (current.refIncisorMm <= 0 || current.refMolarMm <= 0) {
            Toast.makeText(this, "Ange referensbredd för framtand och 6:a (mm)", Toast.LENGTH_LONG).show();
            return;
        }
        int missing = 0;
        for (double p : current.px) if (p <= 0) missing++;
        if (missing > 0) {
            Toast.makeText(this, missing + " tänder saknar mätning — Bolton kräver alla 12 (6:a till 6:a)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        current.done = true;
        if (upper.complete() && lower.complete()) showResult();
        else showInterim(current);
    }

    /** Delresultat för en käke + direkt möjlighet att fota/ladda upp motstående käke. */
    void showInterim(Jaw j) {
        root.removeAllViews();
        root.addView(tv(j.name() + " uppmätt ✓", 22, true));
        root.addView(archTable(j));
        Jaw other = j.upper ? lower : upper;
        root.addView(tv("Bolton-kvoterna beräknas när " + other.name().toLowerCase() + " också är uppmätt.", 15, false));
        root.addView(btn("📷 Ta bild på " + other.name().toLowerCase(), v -> {
            pendingUpper = other.upper; startImage(true, true);
        }));
        root.addView(btn("🖼 Ladda upp bild på " + other.name().toLowerCase(), v -> {
            pendingUpper = other.upper; startImage(false, true);
        }));
        root.addView(btn("Till startsidan", v -> showHome()));
    }

    // ---------- Resultat ----------
    void showResult() {
        root.removeAllViews();
        root.addView(tv("Bolton-analys — resultat", 24, true));

        double antU = upper.sumAnterior(), antL = lower.sumAnterior();
        double totU = upper.sumTotal(), totL = lower.sumTotal();
        double antRatio = antL / antU * 100.0;
        double totRatio = totL / totU * 100.0;

        root.addView(archTable(upper));
        root.addView(archTable(lower));
        root.addView(ratioCard("Anterior kvot (3–3)", antL, antU, antRatio, 77.2, 1.65));
        root.addView(ratioCard("Total kvot (6–6)", totL, totU, totRatio, 91.3, 1.91));

        root.addView(tv("Tolkning: avvikelse inom ±1 SD är normalt. Överskott i underkäken "
            + "talar för approximal slipning (IPR) eller extraktion i underkäken alternativt "
            + "uppbyggnad i överkäken — och tvärtom vid överskott i överkäken. "
            + "Kontrollera alltid mot klinisk undersökning och modellanalys.", 14, false));

        Jaw missing = !upper.complete() ? upper : (!lower.complete() ? lower : null);
        if (missing != null)
            root.addView(btn("📷 Fota/ladda upp " + missing.name().toLowerCase(), v -> showHome()));
        root.addView(btn("Till startsidan", v -> showHome()));
        root.addView(btn("Ny patient (rensa allt)", v -> {
            upper = new Jaw(true); lower = new Jaw(false); showHome();
        }));
    }

    // Tandbågstabell som på boltonratio.com/tresD: tandnummer över bredd (mm),
    // med summorna Σ3–3 och Σ6–6. ⚠ = bredd som avviker kraftigt från förväntat mönster.
    View archTable(Jaw j) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(12, 12, 12, 12);
        box.setBackgroundColor(0xFFF2F2F2);
        box.addView(tv(j.name() + " — tandbredder (mm)", 17, true));
        double[] prior = j.upper ? PRIOR_UPPER : PRIOR_LOWER;
        double ps = 0; for (double v : prior) ps += v;
        for (int half = 0; half < 2; half++) {
            LinearLayout row = new LinearLayout(this);
            for (int k = 0; k < 6; k++) {
                int i = half * 6 + k;
                double expectedShare = prior[i] / ps * j.sumTotal();
                boolean warn = Math.abs(j.widthMm(i) - expectedShare) > 0.35 * expectedShare;
                TextView cell = tv(j.teeth[i] + "\n" + fmt(j.widthMm(i)) + (warn ? " ⚠" : ""), 14, k == 5 && half == 0);
                cell.setGravity(android.view.Gravity.CENTER);
                cell.setPadding(4, 8, 4, 8);
                cell.setBackgroundColor(i >= 3 && i <= 8 ? 0xFFDCEBDC : 0xFFFFFFFF);
                cell.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(cell);
            }
            box.addView(row);
        }
        box.addView(tv("Σ 3–3 (anterior): " + fmt(j.sumAnterior()) + " mm    Σ 6–6 (total): "
            + fmt(j.sumTotal()) + " mm", 16, true));
        return box;
    }

    View ratioCard(String title, double mand, double max, double ratio, double ideal, double sd) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(12, 12, 12, 12);
        double sdDev = Math.abs((ratio - ideal) / sd);
        int bg = sdDev <= 1 ? 0xFFDCEBDC : (sdDev <= 2 ? 0xFFFFE8C2 : 0xFFF6D2D2);
        String label = sdDev <= 1 ? "Inom normen" : (sdDev <= 2 ? "Något utanför" : "Klart utanför");
        box.setBackgroundColor(bg);
        box.addView(tv(title + ":  " + fmt(ratio) + " %   (" + label + ")", 19, true));
        box.addView(tv("Underkäke " + fmt(mand) + " mm · Överkäke " + fmt(max)
            + " mm · Norm " + fmt(ideal) + " ± " + fmt(sd) + " %", 15, false));
        box.addView(tv(excessText(mand, max, ideal / 100.0, ratio, ideal, sd), 15, false));
        return box;
    }

    String excessText(double mand, double max, double idealRatio,
                      double ratio, double ideal, double sd) {
        double sdDev = (ratio - ideal) / sd;
        double excessMand = mand - max * idealRatio; // >0 = överskott underkäke
        StringBuilder s = new StringBuilder();
        s.append("Avvikelse ").append(fmt(sdDev)).append(" SD. ");
        if (Math.abs(excessMand) < 0.5) s.append("Ingen kliniskt betydelsefull diskrepans.");
        else if (excessMand > 0) s.append("Överskott i underkäken ≈ ").append(fmt(excessMand)).append(" mm.");
        else s.append("Överskott i överkäken ≈ ").append(fmt(-excessMand)).append(" mm.");
        return s.toString();
    }

    String widthTable(Jaw j) {
        StringBuilder s = new StringBuilder(j.name()).append(": ");
        for (int i = 0; i < 12; i++) {
            s.append(j.teeth[i]).append("=").append(fmt(j.widthMm(i)));
            if (i < 11) s.append("  ");
        }
        return s.toString();
    }

    // ---------- Bildvy med mätpunkter ----------
    class MeasureView extends View {
        Jaw jaw; boolean interactive;
        Paint line = new Paint(), dot = new Paint(), txt = new Paint();
        MeasureView(Activity a, Jaw j, boolean interactive) {
            super(a); this.jaw = j; this.interactive = interactive;
            line.setColor(Color.rgb(14,124,134)); line.setStrokeWidth(4);
            dot.setColor(Color.rgb(220,60,60));
            txt.setColor(Color.WHITE); txt.setTextSize(34);
            setLayoutParams(new LinearLayout.LayoutParams(-1, dp(380)));
            setBackgroundColor(Color.DKGRAY);
        }
        RectF imgRect() {
            float vw = getWidth(), vh = getHeight();
            float iw = jaw.image.getWidth(), ih = jaw.image.getHeight();
            float scale = Math.min(vw/iw, vh/ih);
            float w = iw*scale, h = ih*scale;
            return new RectF((vw-w)/2, (vh-h)/2, (vw+w)/2, (vh+h)/2);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (jaw.image == null) return;
            RectF r = imgRect();
            c.drawBitmap(jaw.image, null, r, null);
            for (int i = 0; i < 12; i++) {
                if (jaw.px[i] <= 0) continue;
                float[] p = jaw.pts[i];
                float x1 = r.left + p[0]*r.width(), y1 = r.top + p[1]*r.height();
                float x2 = r.left + p[2]*r.width(), y2 = r.top + p[3]*r.height();
                c.drawLine(x1, y1, x2, y2, line);
                c.drawCircle(x1, y1, 8, dot); c.drawCircle(x2, y2, 8, dot);
                c.drawText(String.valueOf(jaw.teeth[i]), (x1+x2)/2 - 18, (y1+y2)/2 - 12, txt);
            }
            if (interactive && tapX >= 0)
                c.drawCircle(r.left + tapX*r.width(), r.top + tapY*r.height(), 10, dot);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!interactive || e.getAction() != MotionEvent.ACTION_DOWN) return true;
            RectF r = imgRect();
            float fx = (e.getX() - r.left) / r.width();
            float fy = (e.getY() - r.top) / r.height();
            if (fx < 0 || fx > 1 || fy < 0 || fy > 1) return true;
            onMeasureTap(fx, fy);
            return true;
        }
    }
}
