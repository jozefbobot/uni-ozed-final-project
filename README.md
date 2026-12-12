# StudyBuddy

Študovňa na precvičovanie učiva z PDF, Wordu a PowerPointu. Aplikácia spracuje podklad, pripraví otázky po témach a podtémach a pri vyhodnotení ukáže odkazy na príslušné strany, odseky alebo snímky.

## Spustenie po stiahnutí z GitHubu

StudyBuddy môžeš spustiť cez Docker Desktop na Windowse aj macOS. Na Windowse použi režim **Linux containers**. Ak Docker zobrazuje režim Windows kontajnerov, v jeho menu vyber **Switch to Linux containers**.

V koreňovom priečinku projektu vytvor súbor `.env`. Na macOS použi tento príkaz.

```bash
cp .env.example .env
```

Vo Windows PowerShelli použi tento príkaz.

```powershell
Copy-Item .env.example .env
```

V súbore `.env` doplň svoj kľúč OpenAI do riadka `OPENAI_API_KEY=`. Potom spusti aplikáciu.

```bash
docker compose up --build
```

Otvor [StudyBuddy](http://localhost:8080). Pri prvom spustení s prázdnym úložiskom sú pripravené dve zložky.

- **Databázy** obsahuje podklad *Základy relačných databáz* s deviatimi otázkami a nulovým postupom. Kvíz funguje aj bez API kľúča.
- **VZA** obsahuje jeden podklad *VZA.docx* so zodpovedanými 117 otázkami a známkou **C (87,17 %)** podľa stupnice FPVaI. V detaile podkladu otvor **PDF s výsledkami** a vyber **Stiahnuť PDF**. Zelené, žlté a červené označenia ukazujú výsledky pri jednotlivých odsekoch. Export tejto ukážky funguje aj bez kľúča a bez nainštalovaného Wordu.

Po zadaní API kľúča vyber v ľubovoľnej zložke **Pridať podklad**. Po nahratí PDF, DOCX alebo PPTX StudyBuddy vygeneruje kvíz.

## GPT a lokálny model

Predvolený model OpenAI je `gpt-4.1-mini`. Po zmene kľúča alebo modelu spusti `docker compose up -d --force-recreate studybuddy`. Ak sa podklad nepodarilo spracovať, v jeho detaile klikni na **Spracovať znova**.

Pre lokálny model nainštaluj Ollama a stiahni si napríklad `ollama pull qwen3:4b`. V `.env` nastav `AI_PROVIDER=ollama` a vyber `OLLAMA_MODEL`. Pri spustení v Dockeri môžeš nastaviť `DOCKER_OLLAMA_BASE_URL` na adresu služby dostupnú z kontajnera. Predvolená je `http://host.docker.internal:11434`.

## Spustenie s Javou a Node.js

Potrebuješ **Java 21**, **Maven 3.9** a **Node.js 22**. Vytvor `.env` podľa postupu vyššie a doplň `OPENAI_API_KEY`. Príkazy spusti z koreňa projektu.

```bash
npm --prefix frontend ci
npm --prefix frontend run build
mvn -f backend/pom.xml clean package
java -jar backend/target/studybuddy.jar
```

Pri úprave Reactu môžeš spustiť `npm --prefix frontend run dev` a otvoriť [Vite](http://localhost:5173). Vývojový server smeruje požiadavky API na Spring Boot na porte 8080.

Lokálne sa zložky, stupnice, otázky a pokusy ukladajú do SQLite v `data/`. Súbory sú v `data/uploads/`. Docker používa pomenovaný zväzok `studybuddy-data`. Pre PostgreSQL zostav backend s profilom `-Ppostgres` a nastav `STUDYBUDDY_DATABASE_URL`, `STUDYBUDDY_DATABASE_USER` a `STUDYBUDDY_DATABASE_PASSWORD`. Pre štart s prázdnou študovňou nastav `STUDYBUDDY_DEMO_ENABLED=false` pred prvým spustením.

Zložky a podklady môžeš odstrániť ikonou koša. Po potvrdení sa odstránia aj príslušné súbory a uložené odpovede. Na počítači môžeš tlačidlom v hornej lište zúžiť bočný panel na ikony.

## Spracovanie a hodnotenie

- StudyBuddy prijíma `.pdf`, `.docx` a `.pptx` do 20 MB. Text spracúva po častiach podľa veľkosti dokumentu a zvoleného cieľa pokrytia. Pri obrázkovom PDF vie GPT spracovať originálny súbor. Pre lokálny model priprav PDF s textovou vrstvou.
- Cieľ pokrytia vyberieš posuvníkom v nastaveniach zložky aj pri nahrávaní podkladu. Predvolená hodnota je 75 %. Aplikácia meria podiel slov v citovaných zdrojoch alebo podiel citovaných strán pri obrázkovom PDF. V detaile podkladu zobrazí dosiahnutú hodnotu a pri nižšom pokrytí umožní doplniť otázky pri zachovaní pokusov.
- Kvíz obsahuje výber z možností aj krátke otvorené otázky. Spring Boot vyhodnocuje výber z možností podľa kľúča. Model posudzuje otvorenú odpoveď podľa dvoch kritérií a každé splnené kritérium má hodnotu pol bodu. Študent dostane spätnú väzbu a zdroj.
- Podtéma je overená po troch rôznych zodpovedaných otázkach. Do skóre otázky vstupuje posledný pokus. Skóre podkladu je priemer overených podtém a zobrazuje sa spolu s ich počtom.
- Pri každej podtéme je minigraf posledných výsledkov. Stĺpce ukazujú, ako sa jej skóre menilo po uložených odpovediach, od najstaršieho výsledku vľavo.
- V **Simulácii skúšky** vyber jeden alebo viac podkladov, počet otázok a prípadne časový limit. Z každého vybraného podkladu sa použije aspoň jedna otázka. Po uplynutí limitu sa skúška odovzdá automaticky. V **Histórii skúšok** môžeš každý výsledok otvoriť, pozrieť si odpovede a hodnotenie alebo ho odstrániť. Minigrafy podtém vychádzajú z precvičovacích kvízov.
- Po zodpovedaní všetkých otázok podkladu môžeš otvoriť alebo stiahnuť **PDF s výsledkami**. Zelená označuje správne odpovede, žltá polovičný bod alebo zmiešané výsledky pri rovnakom úryvku a červená nesprávne odpovede. Vo Worde sa farbia citované odseky, v prezentácii citované snímky a v PDF citované strany.
- PDF vychádza z pôvodného súboru alebo jeho exportu. Pri spustení cez Docker zabezpečuje prevod dokumentov LibreOffice v kontajneri. Pri priamom spustení s Javou na macOS StudyBuddy použije Microsoft Word alebo PowerPoint z priečinka Aplikácie, ak sú dostupné. Pri prvom exporte môže macOS požiadať o povolenie ovládania Office. Pri priamom spustení s Javou na Windowse potrebuje automatický prevod LibreOffice s príkazom `soffice` dostupným v `PATH`. V dialógu môžeš priložiť aj vlastný PDF export z Wordu alebo PowerPointu. Pri prezentácii exportuj všetky snímky po jednej na stranu.
- V nastaveniach zložky si môžeš vybrať **Štandardnú**, **FPVaI** alebo vlastnú stupnicu. Vo vlastnej stupnici určíš najnižšie percento každého pásma, farbu a voliteľné označenie, napríklad známku.

Backendové testy spustíš príkazom `mvn -f backend/pom.xml test`. Aplikácia je pripravená na lokálne používanie jedným študentom.
