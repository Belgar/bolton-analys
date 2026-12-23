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
        float[][][] arc = new float[12][][]; // mätlinje per tand (distal->mesial) längs tandytan
        double[] overrideMm = new double[12]; // manuellt ändrad bredd, 0 = automatisk
        boolean frontUp = true; double segScore = -1e18;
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
            if (overrideMm[i] > 0) return overrideMm[i];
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
        root.addView(tv("Bolton analys", 28, true));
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
        // Vänd bilden så fronttänderna hamnar uppåt för överkäken och
        // incisiverna nedåt för underkäken. Alla fyra rotationer provas;
        // den med rätt frontriktning och bäst tanddetektion väljs.
        bmp = orientImage(bmp, isUpper);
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
    Bitmap orientImage(Bitmap bmp, boolean isUpper) {
        Bitmap best = bmp; double bestScore = -1e18;
        for (int rot = 0; rot < 4; rot++) {
            Bitmap r = bmp;
            if (rot > 0) {
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.postRotate(rot * 90);
                r = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            }
            Jaw probe = new Jaw(isUpper); probe.image = r;
            boolean ok = false;
            try { ok = segmentTeeth(probe); } catch (Exception e) { }
            if (ok && probe.frontUp == isUpper && probe.segScore > bestScore) {
                bestScore = probe.segScore; best = r;
            }
        }
        return best;
    }

    boolean guessUpperJaw(Bitmap bmp) {
        // Överkäke: gommen fyller bågens insida (modellen är massiv i mitten).
        // Underkäke: insidan är ihålig (bakgrund syns innanför tandbågen).
        int w = bmp.getWidth(), h = bmp.getHeight();
        int step = Math.max(1, Math.min(w,h)/200);
        // Modellmask: ljus och omättad
        int x0=w,x1=0,y0=h,y1=0;
        for (int y=0;y<h;y+=step) for (int x=0;x<w;x+=step) {
            int c=bmp.getPixel(x,y); int r=Color.red(c),g=Color.green(c),b=Color.blue(c);
            int mx=Math.max(r,Math.max(g,b)), mn=Math.min(r,Math.min(g,b));
            if (mx>110 && mx-mn<55) { x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,y);y1=Math.max(y1,y); }
        }
        if (x1<=x0||y1<=y0) return true;
        int cx=(x0+x1)/2, cy=y0+(y1-y0)*55/100;
        int rx=(x1-x0)/2, ry=(y1-y0)/2;
        int filled=0,total=0;
        for (int y=y0;y<y1;y+=step) for (int x=x0;x<x1;x+=step) {
            double dx=(x-cx)/(rx*0.55), dy=(y-cy)/(ry*0.55);
            if (dx*dx+dy*dy>1) continue;
            int c=bmp.getPixel(x,y); int r=Color.red(c),g=Color.green(c),b=Color.blue(c);
            int mx=Math.max(r,Math.max(g,b)), mn=Math.min(r,Math.min(g,b));
            total++; if (mx>110 && mx-mn<55) filled++;
        }
        return total>0 && (double)filled/total > 0.55;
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
    static final double[] PRIOR_UPPER = {10.0,6.5,7.2,7.7,6.7,8.7,8.6,6.7,7.7,7.2,6.5,10.0};
    static final double[] PRIOR_LOWER = {11.2,6.9,7.1,6.8,6.0,5.4,5.3,6.1,6.9,7.1,6.9,11.2};

    /**
     * Automatisk tandmätning, tränad/validerad mot verklig modellbild 2026-12-23.
     * Enfärgade modeller (3D-print/gips) har inga färggränser mellan tänderna,
     * så komponentsegmentering fungerar inte. I stället:
     * 1) modellen segmenteras mot bakgrunden (låg mättnad), stativet skärs bort,
     * 2) en ellips anpassas till tandbågen,
     * 3) "fårevidens" (lokal mörkhet) samplas längs bågen — kontaktpunkterna
     *    mellan tänderna är mörka fåror,
     * 4) dynamisk programmering väljer 14 tandgränser (7:a till 7:a) som
     *    maximerar fårevidens och samtidigt följer förväntade tandproportioner
     *    (Prakash & Chitra 2020). De mittersta 12 är 16–26 resp. 46–36.
     */
    boolean segmentTeeth(Jaw j) {
        Bitmap src = j.image;
        int maxDim = 700;
        float sc = Math.min(1f, (float) maxDim / Math.max(src.getWidth(), src.getHeight()));
        int w = Math.max(1, Math.round(src.getWidth() * sc));
        int h = Math.max(1, Math.round(src.getHeight() * sc));
        Bitmap bmp = Bitmap.createScaledBitmap(src, w, h, true);
        int[] pix = new int[w * h];
        bmp.getPixels(pix, 0, w, 0, 0, w, h);
        double[] gray = new double[w * h];
        boolean[] mask = new boolean[w * h];
        for (int i = 0; i < w * h; i++) {
            int r = Color.red(pix[i]), g = Color.green(pix[i]), b = Color.blue(pix[i]);
            gray[i] = (r + g + b) / 3.0;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            mask[i] = mx > 110 && mx - mn < 55;
        }
        // Största sammanhängande komponenten = modellen
        int[] label = new int[w * h]; java.util.Arrays.fill(label, -1);
        int[] stack = new int[w * h];
        int bestLabel = -1, bestSize = 0, nLab = 0;
        for (int i = 0; i < w * h; i++) {
            if (!mask[i] || label[i] >= 0) continue;
            int sp = 0, size = 0; stack[sp++] = i; label[i] = nLab;
            while (sp > 0) {
                int cur = stack[--sp]; size++;
                int x = cur % w, y = cur / w;
                if (x + 1 < w && mask[cur+1] && label[cur+1] < 0) { label[cur+1] = nLab; stack[sp++] = cur+1; }
                if (x > 0 && mask[cur-1] && label[cur-1] < 0) { label[cur-1] = nLab; stack[sp++] = cur-1; }
                if (y + 1 < h && mask[cur+w] && label[cur+w] < 0) { label[cur+w] = nLab; stack[sp++] = cur+w; }
                if (y > 0 && mask[cur-w] && label[cur-w] < 0) { label[cur-w] = nLab; stack[sp++] = cur-w; }
            }
            if (size > bestSize) { bestSize = size; bestLabel = nLab; }
            nLab++;
        }
        if (bestSize < 2000) return false;
        for (int i = 0; i < w * h; i++) mask[i] = label[i] == bestLabel;
        // Skär bort stativ: rader under bredaste raden där bredden faller <55 %
        int[] rowW = new int[h]; int maxRowW = 0, yMaxRow = 0;
        for (int y = 0; y < h; y++) { for (int x = 0; x < w; x++) if (mask[y*w+x]) rowW[y]++;
            if (rowW[y] > maxRowW) { maxRowW = rowW[y]; yMaxRow = y; } }
        int cut = h;
        for (int y = yMaxRow; y < h; y++) if (rowW[y] < 0.55 * maxRowW) { cut = y; break; }
        for (int y = cut; y < h; y++) for (int x = 0; x < w; x++) mask[y*w+x] = false;
        int x0 = w, x1 = 0, y0 = h, y1 = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (mask[y*w+x]) {
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
        }
        if (x1 - x0 < 80 || y1 - y0 < 80) return false;
        double cx = (x0 + x1) / 2.0, rx = (x1 - x0) / 2.0;
        // Fronten är motsatt stativet/bågens öppning: skars stativet bort
        // nedtill är fronten uppåt. Annars avgör maskens avsmalning.
        boolean frontUp;
        if (cut < h) frontUp = true;
        else {
            int topW = 0, botW = 0;
            for (int y = y0; y < y0 + (y1-y0)/4; y++) topW += rowW[y];
            for (int y = y1 - (y1-y0)/4; y < y1; y++) botW += rowW[y];
            frontUp = topW < botW; // fronten är smalare än molarpartiet
        }
        double bestScore = -1e18; double[] bestPx = null; float[][] bestPts = null; float[][][] bestArc = null;
        for (int flip = 0; flip < 1; flip++) {
            double cy = frontUp ? y0 + (y1 - y0) * 0.62 : y1 - (y1 - y0) * 0.62;
            double ry = Math.abs(cy - (frontUp ? y0 : y1));
            double[] res = dpArch(j, gray, mask, w, h, cx, cy, rx * 0.94, ry * 0.96, frontUp, sc, src);
            if (res != null && res[0] > bestScore) {
                bestScore = res[0]; bestPx = j.px.clone();
                bestPts = new float[12][];
                for (int i = 0; i < 12; i++) bestPts[i] = j.pts[i] == null ? null : j.pts[i].clone();
                bestArc = j.arc;
            }
        }
        j.frontUp = frontUp; j.segScore = bestScore;
        if (bestPx == null) return false;
        j.px = bestPx; j.pts = bestPts; j.arc = bestArc;
        return true;
    }

    // DP längs tandbågen. Returnerar {poäng} och fyller j.px/j.pts, eller null.
    double[] dpArch(Jaw j, double[] gray, boolean[] mask, int w, int h, double cx, double cy,
                    double rx, double ry, boolean frontUp, float sc, Bitmap src) {
        // Lokal mörkhet via integralbild (boxblur radie 6)
        double[] integ = new double[(w+1)*(h+1)];
        for (int y = 0; y < h; y++) { double rs = 0;
            for (int x = 0; x < w; x++) { rs += gray[y*w+x];
                integ[(y+1)*(w+1)+x+1] = integ[y*(w+1)+x+1] + rs; } }
        // Vinkelparameter t: fronten vid -90° (upp) resp. +90° (ned)
        double tFront = frontUp ? -90 : 90;
        int N = 501; double t0 = tFront - 125, dt = 0.5;
        double[] ev = new double[N];
        for (int i = 0; i < N; i++) {
            double t = Math.toRadians(t0 + i * dt), sum = 0; int m = 0;
            for (double s = 0.72; s <= 0.95; s += 0.04) {
                int x = (int) Math.round(cx + rx * s * Math.cos(t));
                int y = (int) Math.round(cy + ry * s * Math.sin(t));
                if (x < 7 || x >= w-7 || y < 7 || y >= h-7 || !mask[y*w+x]) continue;
                double blur = (integ[(y+7)*(w+1)+x+7] - integ[(y-6)*(w+1)+x+7]
                             - integ[(y+7)*(w+1)+x-6] + integ[(y-6)*(w+1)+x-6]) / 169.0;
                sum += Math.max(0, blur - gray[y*w+x]); m++;
            }
            ev[i] = m > 0 ? sum / m : 0;
        }
        // Utjämna evidensen
        double[] evs = new double[N];
        for (int i = 0; i < N; i++) { double s = 0; int m = 0;
            for (int k = -2; k <= 2; k++) { int ii = i+k; if (ii<0||ii>=N) continue; s += ev[ii]; m++; }
            evs[i] = s / m; }
        // Prior för 14 tänder (7:a till 7:a)
        double[] base = j.upper ? PRIOR_UPPER : PRIOR_LOWER;
        double[] prior = new double[14];
        prior[0] = prior[13] = 10.5;
        System.arraycopy(base, 0, prior, 1, 12);
        double ps = 0; for (double v : prior) ps += v;
        for (int i = 0; i < 14; i++) prior[i] /= ps;
        double lam = 120.0;
        double[][] dp = new double[15][N]; int[][] par = new int[15][N];
        for (int k = 0; k < 15; k++) java.util.Arrays.fill(dp[k], -1e18);
        java.util.Arrays.fill(dp[0], 0);
        for (int k = 1; k <= 14; k++) {
            double exp = prior[k-1] * 560;
            for (int i = 0; i < N; i++) {
                int lo = Math.max(0, (int)(i - exp * 1.9));
                int hi = Math.max(lo, (int)(i - exp * 0.45));
                double best = -1e18; int bj = lo;
                for (int jj = lo; jj < hi; jj++) {
                    if (dp[k-1][jj] <= -1e17) continue;
                    double width = i - jj;
                    double score = dp[k-1][jj] - lam * Math.pow((width - exp) / exp, 2)
                                 + (k > 1 ? evs[jj] * 6 : 0);
                    if (score > best) { best = score; bj = jj; }
                }
                dp[k][i] = best; par[k][i] = bj;
            }
        }
        int end = (int)(N * 0.8); double bestEnd = -1e18;
        for (int i = end; i < N; i++) if (dp[14][i] > bestEnd) { bestEnd = dp[14][i]; end = i; }
        if (bestEnd <= -1e17) return null;
        int[] bounds = new int[15]; bounds[14] = end;
        for (int k = 14; k >= 1; k--) bounds[k-1] = par[k][bounds[k]];
        // Varje tand mäts för sig: från mest distala till mest mesiala ytan
        // längs tandens egen kontur. Kontaktpunkten lokaliseras som den
        // mörkaste fåran; mellan kontaktpunkterna följer mätlinjen den
        // ljusaste vägen över tandkronan (DP över radiell position), så
        // linjen anpassar sig efter bågen och varje tands läge — ingen ellips.
        double[][] cp = new double[13][2]; double[] cpS = new double[13];
        for (int i = 0; i < 13; i++) {
            double tDeg = t0 + bounds[i+1] * dt;
            double bestDark = -1, bestS = 0.86;
            for (double ss = 0.66; ss <= 0.961; ss += 0.02) {
                double t = Math.toRadians(tDeg);
                int x = (int)Math.round(cx + rx*ss*Math.cos(t));
                int y = (int)Math.round(cy + ry*ss*Math.sin(t));
                if (x < 7 || x >= w-7 || y < 7 || y >= h-7 || !mask[y*w+x]) continue;
                double blur = (integ[(y+7)*(w+1)+x+7] - integ[(y-6)*(w+1)+x+7]
                             - integ[(y+7)*(w+1)+x-6] + integ[(y-6)*(w+1)+x-6]) / 169.0;
                // Fåra på modellen, med straff för punkter långt från tandradens mittband
                double dark = Math.max(0, blur - gray[y*w+x]) - Math.abs(ss - 0.84) * 60;
                if (dark > bestDark) { bestDark = dark; bestS = ss; }
            }
            cpS[i] = bestS;
            double t = Math.toRadians(tDeg);
            cp[i][0] = cx + rx*bestS*Math.cos(t);
            cp[i][1] = cy + ry*bestS*Math.sin(t);
        }
        int SEG = 24, NS = 17;
        double[] sVals = new double[NS];
        for (int i = 0; i < NS; i++) sVals[i] = 0.68 + i * 0.02;
        for (int tooth = 0; tooth < 12; tooth++) {
            double tA = t0 + bounds[tooth+1] * dt, tB = t0 + bounds[tooth+2] * dt;
            double[][] dp2 = new double[SEG+1][NS]; int[][] par2 = new int[SEG+1][NS];
            for (int si = 0; si < NS; si++) dp2[0][si] = -Math.abs(sVals[si]-cpS[tooth]) * 400;
            for (int i = 1; i <= SEG; i++) {
                double tDeg = tA + (tB - tA) * i / SEG;
                double t = Math.toRadians(tDeg);
                for (int si = 0; si < NS; si++) {
                    int x = (int)Math.round(cx + rx*sVals[si]*Math.cos(t));
                    int y = (int)Math.round(cy + ry*sVals[si]*Math.sin(t));
                    double bright = (x>=0&&x<w&&y>=0&&y<h) ? gray[y*w+x] : 0;
                    double best = -1e18; int bj = 0;
                    for (int sj = 0; sj < NS; sj++) {
                        double sc2 = dp2[i-1][sj] - Math.abs(sVals[si]-sVals[sj]) * 300;
                        if (sc2 > best) { best = sc2; bj = sj; }
                    }
                    dp2[i][si] = best + bright * 0.6; par2[i][si] = bj;
                }
            }
            int si = 0; double bestEnd2 = -1e18;
            for (int k = 0; k < NS; k++) {
                double v = dp2[SEG][k] - Math.abs(sVals[k]-cpS[tooth+1]) * 400;
                if (v > bestEnd2) { bestEnd2 = v; si = k; }
            }
            int[] pathS = new int[SEG+1]; pathS[SEG] = si;
            for (int i = SEG; i >= 1; i--) { si = par2[i][si]; pathS[i-1] = si; }
            float[][] line = new float[SEG+1][2];
            double len = 0, lx = 0, ly = 0;
            for (int i = 0; i <= SEG; i++) {
                double t = Math.toRadians(tA + (tB - tA) * i / SEG);
                double x = cx + rx*sVals[pathS[i]]*Math.cos(t);
                double y = cy + ry*sVals[pathS[i]]*Math.sin(t);
                if (i == 0) { x = cp[tooth][0]; y = cp[tooth][1]; }
                if (i == SEG) { x = cp[tooth+1][0]; y = cp[tooth+1][1]; }
                if (i > 0) len += Math.hypot(x-lx, y-ly);
                lx = x; ly = y;
                double fx = cp[tooth][0] + (cp[tooth+1][0]-cp[tooth][0]) * i / SEG;
                double fy = cp[tooth][1] + (cp[tooth+1][1]-cp[tooth][1]) * i / SEG;
                line[i][0] = (float)(fx / sc / src.getWidth());
                line[i][1] = (float)(fy / sc / src.getHeight());
            }
            // Rak linje mellan distal- och mesialpunkten (tanden som
            // rektangel/parallellogram: sträckan mellan sidorna, ej hörnen)
            j.px[tooth] = Math.hypot(cp[tooth+1][0]-cp[tooth][0],
                                     cp[tooth+1][1]-cp[tooth][1]) / sc;
            j.arc[tooth] = line;
            j.pts[tooth] = new float[]{line[0][0], line[0][1], line[SEG][0], line[SEG][1]};
        }
        // Kvadrantplacering: DP-serien börjar på bildens vänstra sida.
        // Överkäke med fronten uppåt: vänster = kvadrant 1 (16 först) ✓.
        // Underkäke med fronten uppåt: vänster = kvadrant 3, så serien vänds
        // så att kvadrant 4 hamnar på bildens högra sida och referenserna
        // (41/46) appliceras på rätt tänder. Motsvarande för fronten nedåt.
        if (j.upper != frontUp) {
            double[] px2 = new double[12]; float[][] pts2 = new float[12][];
            float[][][] arc2 = new float[12][][];
            for (int i = 0; i < 12; i++) {
                px2[i] = j.px[11-i]; pts2[i] = j.pts[11-i]; arc2[i] = j.arc[11-i];
            }
            j.px = px2; j.pts = pts2; j.arc = arc2;
        }
        return new double[]{bestEnd};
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
        root.addView(tv("Granska att linjerna ligger på tandgränserna:", 14, false));
        root.addView(new MeasureView(this, j, false));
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

        root.addView(new MeasureView(this, upper, false));
        root.addView(archTable(upper));
        root.addView(new MeasureView(this, lower, false));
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
                final int ti = i;
                cell.setOnClickListener(v -> editWidth(j, ti));
                row.addView(cell);
            }
            box.addView(row);
        }
        box.addView(tv("Tryck på en tandbredd för att ändra den manuellt.", 13, false));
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

    void editWidth(Jaw j, int i) {
        EditText field = numField("Tand " + j.teeth[i] + " bredd (mm)", j.widthMm(i));
        new android.app.AlertDialog.Builder(this)
            .setTitle("Ändra tandbredd " + j.teeth[i])
            .setMessage("Automatiskt uppmätt: " + fmt(j.px[i] * j.scaleAt(i)) + " mm. "
                + "Ange ny bredd, eller lämna tomt för att återgå till automatisk.")
            .setView(field)
            .setPositiveButton("Spara", (d, w) -> {
                double v = parseNum(field);
                j.overrideMm[i] = v > 0 ? v : 0;
                if (upper.complete() && lower.complete()) showResult(); else showInterim(j);
            })
            .setNegativeButton("Avbryt", null)
            .show();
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
            int[] colors = {0xFF1565C0,0xFFC62828,0xFFF9A825,0xFF2E7D32,0xFF6A1B9A,0xFF00838F};
            for (int i = 0; i < 12; i++) {
                if (jaw.px[i] <= 0) continue;
                // Exakt två punkter per tand (distal + mesial) med rak linje
                // emellan. Linjerna binds inte ihop mellan tänderna: varje
                // tands linje kortas av vid ändarna så det blir ett avbrott
                // mot granntanden, och punkterna har tandens egen färg.
                float[] p = jaw.pts[i];
                float x1 = r.left + p[0]*r.width(), y1 = r.top + p[1]*r.height();
                float x2 = r.left + p[2]*r.width(), y2 = r.top + p[3]*r.height();
                float gap = 0.12f;
                float gx1 = x1 + (x2-x1)*gap, gy1 = y1 + (y2-y1)*gap;
                float gx2 = x2 - (x2-x1)*gap, gy2 = y2 - (y2-y1)*gap;
                Paint lp = new Paint(); lp.setColor(colors[i % colors.length]);
                lp.setStrokeWidth(6); lp.setStyle(Paint.Style.STROKE);
                lp.setStrokeCap(Paint.Cap.ROUND); lp.setAntiAlias(true);
                c.drawLine(gx1, gy1, gx2, gy2, lp);
                Paint dp = new Paint(); dp.setColor(colors[i % colors.length]);
                dp.setAntiAlias(true);
                c.drawCircle(gx1, gy1, 9, dp); c.drawCircle(gx2, gy2, 9, dp);
                Paint wp = new Paint(); wp.setColor(Color.WHITE); wp.setAntiAlias(true);
                c.drawCircle(gx1, gy1, 4, wp); c.drawCircle(gx2, gy2, 4, wp);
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
