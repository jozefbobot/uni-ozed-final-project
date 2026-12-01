# StudyBuddy

Študovňa na precvičovanie učiva z PDF, Wordu a PowerPointu. Aplikácia spracuje podklad, pripraví otázky po témach a podtémach a pri vyhodnotení ukáže odkazy na príslušné strany, odseky alebo snímky.

## Spustenie s Dockerom

V priečinku projektu spusti Docker Desktop a potom tieto príkazy.

```bash
cp .env.example .env
docker compose up --build
```

Otvor [StudyBuddy](http://localhost:8080). V zložke **Databázy** je ukážkové PDF s kvízom a výsledkami, ktoré fungujú aj bez API kľúča. Pri otvorených odpovediach v ukážke sa použijú kľúčové slová.

## GPT a lokálny model

V súbore `.env` nechaj `AI_PROVIDER=openai` a doplň hodnotu `OPENAI_API_KEY`. Predvolený model je `gpt-4.1-mini`. Po zmene spusti `docker compose up -d --force-recreate studybuddy`. Ak si už nahral vlastný podklad, v jeho detaile klikni na **Spracovať znova**.

Pre lokálny model nainštaluj Ollama a stiahni si napríklad `ollama pull qwen3:4b`. V `.env` nastav `AI_PROVIDER=ollama` a vyber `OLLAMA_MODEL`. Pri spustení v Dockeri môžeš nastaviť `DOCKER_OLLAMA_BASE_URL` na adresu služby dostupnú z kontajnera. Predvolená je `http://host.docker.internal:11434`.

## Spustenie s Javou a Node.js

Potrebuješ **Java 21**, **Maven 3.9** a **Node.js 22**. Príkazy spusti z koreňa projektu.

```bash
cp .env.example .env
npm --prefix frontend ci
npm --prefix frontend run build
mvn -f backend/pom.xml clean package
java -jar backend/target/studybuddy.jar
```

Pri úprave Reactu môžeš spustiť `npm --prefix frontend run dev` a otvoriť [Vite](http://localhost:5173). Vývojový server smeruje požiadavky API na Spring Boot na porte 8080.

Lokálne sa zložky, stupnice, otázky a pokusy ukladajú do SQLite v `data/`. Súbory sú v `data/uploads/`. Docker používa pomenovaný zväzok `studybuddy-data`. Pre PostgreSQL zostav backend s profilom `-Ppostgres` a nastav `STUDYBUDDY_DATABASE_URL`, `STUDYBUDDY_DATABASE_USER` a `STUDYBUDDY_DATABASE_PASSWORD`. Pre štart s prázdnou študovňou nastav `STUDYBUDDY_DEMO_ENABLED=false` pred prvým spustením.

## Spracovanie a hodnotenie

- StudyBuddy prijíma `.pdf`, `.docx` a `.pptx` do 20 MB. Text bežného dokumentu ide do modelu v jednej požiadavke aj s označenou polohou úryvkov. Dlhšie texty aplikácia spracúva po častiach. Pri obrázkovom PDF vie GPT spracovať originálny súbor. Pre lokálny model priprav PDF s textovou vrstvou.
- Kvíz obsahuje výber z možností aj krátke otvorené otázky. Spring Boot vyhodnocuje výber z možností podľa kľúča. Model posudzuje otvorenú odpoveď podľa dvoch kritérií a každé splnené kritérium má hodnotu pol bodu. Študent dostane spätnú väzbu a zdroj.
- Podtéma je overená po troch rôznych zodpovedaných otázkach. Do skóre otázky vstupuje posledný pokus. Skóre podkladu je priemer overených podtém a zobrazuje sa spolu s ich počtom.
- V nastaveniach zložky si môžeš vybrať **Štandardnú**, **FPVaI** alebo vlastnú stupnicu. Vo vlastnej stupnici určíš najnižšie percento každého pásma, farbu a voliteľné označenie, napríklad známku.

Backendové testy spustíš príkazom `mvn -f backend/pom.xml test`. Aplikácia je pripravená na lokálne používanie jedným študentom.
