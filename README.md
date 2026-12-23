# Bolton Analys

Android-app för Bolton-analys av bettet utifrån ocklusala foton av tandbågar/modeller.

## Funktion

1. Ta en bild med kameran eller ladda upp en bild av tandbågen från ocklusalplanet.
2. Appen gissar automatiskt vilken käke det är (över-/underkäke) — användaren bekräftar eller byter.
3. Ange verklig bredd (mm, skjutmått) för två referenständer i käken:
   en framtand (11 resp. 41) och en första molar/6:a (16 resp. 46).
4. Markera varje tands mesial- och distalyta med två tryck, i ordning 6:a till 6:a.
   Skalan (mm/pixel) interpoleras längs tandbågen mellan de två referenserna
   för att kompensera perspektivförvrängning mellan front och sidopartier.
5. Delresultat för käken visas direkt, med knapp för att fota/ladda upp motstående käke.
6. När båda käkarna är uppmätta presenteras:
   - **Anterior kvot** (3:a–3:a), ideal 77,2 ± 1,65 %
   - **Total kvot** (6:a–6:a), ideal 91,3 ± 1,91 %
   - Avvikelse i SD och överskott i mm i respektive käke
   - Samtliga tandbredder

All beräkning sker lokalt på telefonen. Inga bilder lämnar enheten.
Resultatet är ett hjälpmedel och ersätter inte klinisk bedömning.

## Bygg

Kräver JDK 17 och Android SDK (build-tools 35, platform android-35).
`build.sh` pekar på den lokala toolchainen i `../fitdays-sync-app/toolchain`
och producerar `BoltonAnalys-<version>.apk` signerad med en lokal debug-nyckel
(`app/debug.keystore`, ingår ej i repot).

## Versioner

- **2.1** — kontaktpunkterna tvingas ligga på modellen (mask) och nära
  tandradens mittband; bågellipsen krymps mot tandraden i stället för
  modellbasens ytterkant, så punkterna inte hamnar utanför tänderna.
- **2.0** — presentation exakt som klinisk annotation: två punkter per tand
  (distal + mesial) i tandens färg med rak linje emellan, linjerna binds
  inte ihop mellan tänderna.
- **1.9** — tandbredden mäts som rak linje mellan distal- och mesialpunkten
  (tanden som rektangel/parallellogram, sträckan mellan sidorna) och ritas
  som rak färgad linje per tand. Bilden vänds automatiskt så överkäkens
  fronttänder hamnar uppåt och underkäkens incisiver nedåt (alla fyra
  rotationer provas mot tanddetektionen).
- **1.8** — orientering avgörs av stativet/bågens öppning (övermätningen
  blev felvänd), käkigenkänning via gommens fyllnad (massiv mitt = överkäke,
  ihålig = underkäke), varje tands mätlinje följer tandkronans ljusaste väg
  mellan kontaktfårorna i stället för en ellips, och fårevidens väger tyngre
  mot priorproportionerna. Startsidan heter "Bolton analys". Ändrad bredd
  räknar om summor/kvoter direkt.
- **1.7** — kvadrantfix för underkäken: med fronten uppåt i bilden ligger
  kvadrant 3 till vänster, så tandserien vänds så kvadrant 4 hamnar på
  bildens högra sida och referensbredderna (41/46) appliceras på rätt
  tänder (tidigare speglat, vilket förvrängde skalningen). Mest posteriora
  mätpunkten är distalt på 36/46.
- **1.6** — varje tand mäts och presenteras för sig: mätlinjen ritas med
  avbrott vid kontaktpunkterna, ingen sammanhängande båge 16–26, eftersom
  tänderna ofta står oregelbundet i bågen.
- **1.5** — tandbredden mäts som båglängd längs en spline genom
  kontaktpunkterna, från mest distala till mest mesiala ytan, så bågformen
  kan vara ellips, parabel eller oregelbunden. Resultatet visar bilden med
  färgad mätlinje per tand (som klinisk annotation), och varje presenterad
  bredd kan tryckas på och ändras manuellt; summor/kvoter räknas om direkt.
- **1.4** — omgjord tanddetektion efter test på verklig 3D-printad modell:
  enfärgade modeller har inga färggränser mellan tänderna, så i stället
  segmenteras modellen mot bakgrunden, stativet skärs bort, en ellips
  anpassas till tandbågen och dynamisk programmering väljer tandgränserna
  (7:a till 7:a, mittersta 12 används) efter mörka kontaktfåror längs bågen
  + förväntade tandproportioner. Resultatsidan visar bilden med gränslinjer
  för granskning. Validerad på Magnus modellbild 2026-12-23.
- **1.3** — bättre automatisk tandmätning: tio segmenteringsvarianter
  (trösklar/erosion) provas och den vars breddmönster bäst matchar förväntade
  tandproportioner ur Prakash & Chitra 2020 (PMC7787516) väljs; orimliga
  bredder flaggas med ⚠. Presentation som boltonratio.com/tresD Models:
  tandbågstabell 16–26 / 46–36 med bredd per tand, Σ3–3 och Σ6–6, samt
  kvotkort färgade grönt/orange/rött efter avvikelse i SD med överskott i mm.
- **1.2** — förenklat flöde i tre steg: (1) ladda upp/ta bild, (2) skriv in kända
  bredder för framtand (11/41) och 6:a (16/46), (3) appen mäter direkt alla
  tänder (16–26 respektive 46–36) från bilden och presenterar Bolton-analysen.
- **1.1** — kameran fixad (paketsynlighet för kameraintent på Android 11+) och
  automatisk tandmätning från bilden: ljusa tandpixlar segmenteras i 12
  komponenter, en cirkel anpassas till tandcentroiderna och varje tands
  vinkelutbredning ger pixelbredden, som skalas med referensbredderna.
  Manuell markering finns kvar som granskning/justering och reservväg.
- **1.0** — första versionen: bilduppladdning/kamera, automatisk käkgissning med
  bekräftelse, kalibrering mot framtand + 6:a, manuell markering av tandbredder,
  delresultat per käke och full Bolton-analys.

## Kända begränsningar (v1)

- Ingen pinch-zoom i mätvyn — fotografera nära tandbågen för bästa precision.
- Käkgissningen är en enkel bildheuristik och ska alltid bekräftas av användaren.
- Bolton kräver alla 12 tänder per käke (6:a till 6:a); saknade tänder kan inte
  kompenseras i v1.
