import {
  ArrowRight, ArrowUpRight, BookOpen, CircleHelp, Download, FilePlus2, FileText, GraduationCap, LoaderCircle, Plus, Trash2, Upload,
} from "lucide-react";
import { useEffect, useId, useRef, useState } from "react";
import type { FormEvent } from "react";
import { api, DEFAULT_COVERAGE_TARGET, errorMessage } from "./api";
import type { AnswerResult, Band, Folder, Material, MaterialReference, ModelStatus, Quiz, Scale, Source, SourceLabel } from "./api";
import { Dialog, formatPercent, formatSize, QuizAnswerInput, Sources, StatusNotice, plural } from "./components";

function CoverageSlider({ value, onChange, hint }: {
  value: number; onChange: (value: number) => void; hint: string;
}) {
  const id = useId();
  return <div className="field">
    <label htmlFor={id} className="coverage-slider-heading">
      Cieľ pokrytia podkladu <strong aria-hidden="true">{formatPercent(value)}</strong>
    </label>
    <input id={id} className="coverage-range" type="range" min={1} max={100} step={1} value={value}
      aria-valuetext={formatPercent(value)} aria-describedby={id + "-hint"}
      onChange={(event) => onChange(event.target.valueAsNumber)} />
    <p id={id + "-hint"} className="muted small-text">{hint}</p>
  </div>;
}

export function FolderDialog({ folder, scales, close, saved }: {
  folder?: Folder; scales: Scale[]; close: () => void; saved: (folder: Folder) => void;
}) {
  const [name, setName] = useState(folder?.name ?? "");
  const [scale, setScale] = useState(folder?.scaleId ?? scales[0]?.id ?? "standard");
  const [coverageTarget, setCoverageTarget] = useState(folder?.coverageTarget ?? DEFAULT_COVERAGE_TARGET);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError("");
    try {
      saved(await api.saveFolder(name, scale, coverageTarget, folder?.id));
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title={folder ? "Nastavenia zložky" : "Nová zložka"} close={close}>
    <form className="dialog-form" onSubmit={submit}>
      <label className="field">Názov zložky
        <input value={name} onChange={(event) => setName(event.target.value)} placeholder="Napríklad Databázy"
          required maxLength={90} autoFocus />
      </label>
      <label className="field">Stupnica hodnotenia
        <select value={scale} onChange={(event) => setScale(event.target.value)}>
          {scales.map((item) => <option value={item.id} key={item.id}>{item.name}</option>)}
        </select>
      </label>
      <CoverageSlider value={coverageTarget} onChange={setCoverageTarget}
        hint="Predvolený cieľ pre nové podklady v tejto zložke." />
      {error && <StatusNotice error>{error}</StatusNotice>}
      <div className="dialog-actions">
        <button type="button" className="button secondary" onClick={close}>Zrušiť</button>
        <button className="button primary" disabled={busy || !name.trim()}>
          {busy && <LoaderCircle size={16} className="spin" />}{folder ? "Uložiť nastavenia" : "Vytvoriť zložku"}
        </button>
      </div>
    </form>
  </Dialog>;
}

const initialBands = [
  { min: "0", color: "#D94E5C", label: "" }, { min: "50", color: "#DB782C", label: "" },
  { min: "65", color: "#D6AA20", label: "" }, { min: "80", color: "#269769", label: "" },
];

export function ScaleDialog({ close, saved }: { close: () => void; saved: (scale: Scale) => void }) {
  const [name, setName] = useState("");
  const [bands, setBands] = useState(initialBands.map((band, index) => ({ ...band, key: index })));
  const nextKey = useRef(initialBands.length);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError("");
    try {
      const input: Band[] = bands.map((band) => ({ min: Number(band.min), color: band.color, label: band.label }));
      saved(await api.createScale(name, input));
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title="Nová stupnica" close={close} wide>
    <form className="dialog-form" onSubmit={submit}>
      <label className="field">Názov stupnice
        <input value={name} onChange={(event) => setName(event.target.value)} placeholder="Napríklad Môj predmet"
          required maxLength={70} autoFocus />
      </label>
      <div className="field">
        <span>Pásma hodnotenia</span>
        <p className="muted small-text">Pásmo platí od zadaného percenta až po začiatok ďalšieho pásma. Prvé začína na 0 %.</p>
        <div className="band-inputs">
          <div className="band-row band-head" aria-hidden="true"><span>Od %</span><span>Farba</span><span>Označenie</span></div>
          {bands.map((band, index) => <div className="band-row" key={band.key}>
            <input aria-label={`Dolná hranica pásma ${index + 1}`} type="number" step={1} min={0} max={100}
              value={band.min} readOnly={index === 0} required
              onChange={(event) => setBands(bands.map((item) => item.key === band.key ? { ...item, min: event.target.value } : item))} />
            <input aria-label={`Farba pásma ${index + 1}`} className="color-input" type="color" value={band.color}
              onChange={(event) => setBands(bands.map((item) => item.key === band.key ? { ...item, color: event.target.value } : item))} />
            <input aria-label={`Označenie pásma ${index + 1}`} value={band.label} maxLength={24} placeholder="Voliteľné"
              onChange={(event) => setBands(bands.map((item) => item.key === band.key ? { ...item, label: event.target.value } : item))} />
            {index > 0 && <button className="icon-button" type="button" aria-label={`Odstrániť pásmo ${index + 1}`}
              onClick={() => setBands(bands.filter((item) => item.key !== band.key))}><Trash2 size={16} /></button>}
          </div>)}
        </div>
        <button type="button" className="button secondary align-start" disabled={bands.length >= 25}
          onClick={() => setBands([...bands, { key: nextKey.current++, min: "", color: "#5B51D9", label: "" }])}>
          <Plus size={16} />Pridať pásmo
        </button>
      </div>
      {error && <StatusNotice error>{error}</StatusNotice>}
      <div className="dialog-actions">
        <button type="button" className="button secondary" onClick={close}>Zrušiť</button>
        <button className="button primary" disabled={busy || !name.trim()}>
          {busy && <LoaderCircle size={16} className="spin" />}Uložiť stupnicu
        </button>
      </div>
    </form>
  </Dialog>;
}

export function UploadDialog({ folder, model, close, saved }: {
  folder: Folder; model: ModelStatus; close: () => void; saved: (material: Material) => void;
}) {
  const [file, setFile] = useState<File | null>(null);
  const [useImages, setUseImages] = useState(false);
  const [coverageTarget, setCoverageTarget] = useState(folder.coverageTarget ?? DEFAULT_COVERAGE_TARGET);
  const [dragging, setDragging] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const input = useRef<HTMLInputElement>(null);
  const pdf = file?.name.toLowerCase().endsWith(".pdf");

  function choose(candidate?: File) {
    if (!candidate) return;
    setError("");
    if (!/\.(pdf|docx|pptx)$/i.test(candidate.name) || candidate.size === 0 || candidate.size > 20 * 1024 * 1024) {
      setError("Vyber neprázdny PDF, DOCX alebo PPTX s veľkosťou najviac 20 MB.");
      return;
    }
    setFile(candidate);
    setUseImages(false);
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!file) return;
    setBusy(true);
    setError("");
    try {
      saved(await api.upload(folder.id, file, useImages, coverageTarget));
    } catch (failure) {
      setError(errorMessage(failure));
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title="Pridať podklad" close={close}>
    <form className="dialog-form" onSubmit={submit}>
      <p className="muted">Podklad sa uloží do zložky <strong>{folder.name}</strong>.</p>
      <input ref={input} className="sr-only" type="file" accept=".pdf,.docx,.pptx" aria-label="Súbor podkladu"
        tabIndex={-1} onChange={(event) => { choose(event.target.files?.[0]); event.target.value = ""; }} />
      <button type="button" className={`drop-zone ${dragging ? "dragging" : ""}`} disabled={busy}
        onClick={() => input.current?.click()} onDragOver={(event) => { event.preventDefault(); setDragging(true); }}
        onDragLeave={() => setDragging(false)}
        onDrop={(event) => { event.preventDefault(); setDragging(false); if (!busy) choose(event.dataTransfer.files[0]); }}>
        <span className="drop-icon">{file ? <FileText size={23} /> : <Upload size={23} />}</span>
        <strong>{file ? file.name : "Presuň súbor alebo klikni pre výber"}</strong>
        <span>{file ? `${formatSize(file.size)} · Kliknutím súbor zmeníš` : "PDF, DOCX alebo PPTX · do 20 MB"}</span>
      </button>
      {pdf && model.pdfImages && <label className="check-field"><input type="checkbox" checked={useImages}
        onChange={(event) => setUseImages(event.target.checked)} />
        <span><strong>Zahrnúť obrázky z PDF</strong><small>Vhodné, keď sú dôležité grafy, schémy alebo skenované strany.</small></span>
      </label>}
      <CoverageSlider value={coverageTarget} onChange={setCoverageTarget}
        hint="Vyšší cieľ môže vytvoriť viac otázok a predĺžiť spracovanie." />
      {!model.configured && <p className="inline-info">Pre spracovanie vlastného súboru doplň API kľúč v <code>.env</code>.
        Nahratý podklad budeš môcť spracovať po reštarte.</p>}
      {error && <StatusNotice error>{error}</StatusNotice>}
      <div className="dialog-actions">
        <button type="button" className="button secondary" onClick={close}>Zrušiť</button>
        <button className="button primary" disabled={!file || busy}>
          {busy ? <LoaderCircle size={16} className="spin" /> : <FilePlus2 size={16} />}Nahrať podklad
        </button>
      </div>
    </form>
  </Dialog>;
}

export function SourceDialog({ material, source, close }: {
  material: MaterialReference; source: SourceLabel; close: () => void;
}) {
  return <Dialog title={source.label} close={close} wide>
    <p className="muted small-text">{material.fileName}</p>
    <SourceExcerpt material={material} source={source} />
    <div className="dialog-actions"><a className="button secondary" href={api.file(material.id)}>Stiahnuť originál</a></div>
  </Dialog>;
}

function SourceExcerpt({ material, source }: { material: MaterialReference; source: SourceLabel }) {
  const [data, setData] = useState<Source | null>(null);
  const [error, setError] = useState("");
  useEffect(() => {
    let active = true;
    api.source(material.id, source.id).then((value) => { if (active) setData(value); })
      .catch((failure) => { if (active) setError(errorMessage(failure)); });
    return () => { active = false; };
  }, [material.id, source.id]);
  if (error) return <StatusNotice error>{error}</StatusNotice>;
  if (!data) return <StatusNotice>Načítavam úryvok.</StatusNotice>;
  return <div className="excerpt">{data.text || "Na tomto mieste je obrázkový obsah. Otvor originál podkladu."}</div>;
}

export function DeleteDialog({ title, name, description, remove, close }: {
  title: string; name: string; description: string; remove: () => Promise<void>; close: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    try { await remove(); }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setBusy(false); }
  }

  return <Dialog title={title} close={() => { if (!busy) close(); }}>
    <form className="dialog-form" onSubmit={submit}>
      <p className="delete-name"><strong>{name}</strong></p>
      <p className="muted">{description}</p>
      {error && <StatusNotice error>{error}</StatusNotice>}
      <div className="dialog-actions">
        <button type="button" className="button secondary" onClick={close} disabled={busy} autoFocus>Zrušiť</button>
        <button type="submit" className="button danger" disabled={busy}>
          {busy ? <LoaderCircle size={16} className="spin" /> : <Trash2 size={16} />}Odstrániť
        </button>
      </div>
    </form>
  </Dialog>;
}

export function ResultsPdfDialog({ material, close }: { material: Material; close: () => void }) {
  const [layout, setLayout] = useState<File | null>(null);
  const [revision, retry] = useState(0);
  const [result, setResult] = useState<{ url: string; unmatched: number } | null>(null);
  const [error, setError] = useState("");
  const fileName = material.fileName.replace(/\.[^.]+$/, "") + "-vysledky.pdf";

  useEffect(() => {
    const controller = new AbortController();
    let url = "";
    setResult(null);
    setError("");
    api.resultsPdf(material.id, layout, controller.signal).then(({ pdf, unmatched }) => {
      if (controller.signal.aborted) return;
      url = URL.createObjectURL(pdf);
      setResult({ url, unmatched });
    }).catch((failure) => {
      if (!controller.signal.aborted) setError(errorMessage(failure));
    });
    return () => {
      controller.abort();
      if (url) URL.revokeObjectURL(url);
    };
  }, [material.id, layout, revision]);

  return <Dialog title="PDF s výsledkami" close={close}>
    <div className="dialog-form">
      <p className="muted">Farby vychádzajú z poslednej odpovede na každú otázku.</p>
      <ul className="pdf-legend">
        <li><span className="pdf-correct" />Správne</li>
        <li><span className="pdf-partial" />Polovičný bod alebo zmiešané výsledky</li>
        <li><span className="pdf-wrong" />Nesprávne</li>
      </ul>
      {!result && !error && <StatusNotice>Pripravujem PDF s výsledkami.</StatusNotice>}
      {error && <StatusNotice error>{error}</StatusNotice>}
      {!!result?.unmatched && <StatusNotice>
        {result.unmatched} hodnotených úryvkov sa nepodarilo nájsť v PDF. Zostali bez farby.
      </StatusNotice>}
      {material.type !== "PDF" && <details className="pdf-layout" open={error ? true : undefined}>
        <summary>Použiť vlastný PDF export</summary>
        <label className="field">
          {material.type === "WORD"
            ? "Vyber PDF uložený z pôvodného Wordu."
            : "Vyber PDF pôvodnej prezentácie s jednou snímkou na stranu."}
          <input type="file" accept=".pdf,application/pdf" onChange={(event) => {
            const file = event.target.files?.[0];
            if (file) setLayout(file);
          }} />
        </label>
      </details>}
      {error && <div className="dialog-actions">
        <button className="button secondary" onClick={() => retry((value) => value + 1)}>Skúsiť znova</button>
      </div>}
      {result && <div className="dialog-actions">
        <a className="button secondary" href={result.url} download={fileName}><Download size={16} />Stiahnuť PDF</a>
        <a className="button primary" href={result.url} target="_blank" rel="noreferrer">Otvoriť PDF <ArrowUpRight size={16} /></a>
      </div>}
    </div>
  </Dialog>;
}

export function QuizDialog({ material, topic, subtopic, close, onAnswer, openPdf }: {
  material: Material; topic?: string; subtopic?: string; close: () => void; onAnswer: () => void; openPdf?: () => void;
}) {
  const [quiz, setQuiz] = useState<Quiz | null>(null);
  const [index, setIndex] = useState(0);
  const [selected, setSelected] = useState("");
  const [result, setResult] = useState<AnswerResult | null>(null);
  const [showSource, setShowSource] = useState<SourceLabel | null>(null);
  const [totalPoints, setTotalPoints] = useState(0);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const attempt = useRef<string | null>(null);
  const active = useRef(true);

  useEffect(() => {
    active.current = true;
    let current = true;
    api.quiz(material.id, topic, subtopic)
      .then((value) => { if (current) setQuiz(value); })
      .catch((failure) => { if (current) setError(errorMessage(failure)); });
    return () => { current = false; active.current = false; };
  }, [material.id, topic, subtopic]);

  const question = quiz?.questions[index];
  const length = quiz?.questions.length ?? 0;
  const finished = !!quiz && index >= length;

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!question || !selected.trim() || busy || result) return;
    attempt.current ??= crypto.randomUUID();
    setBusy(true);
    setError("");
    try {
      const evaluation = await api.answer(material.id, question.id, attempt.current, selected);
      onAnswer();
      if (!active.current) return;
      setTotalPoints((sum) => sum + evaluation.halfPoints);
      setResult(evaluation);
    } catch (failure) {
      if (active.current) setError(errorMessage(failure));
    } finally {
      if (active.current) setBusy(false);
    }
  }

  function select(answer: string) {
    if (selected !== answer) attempt.current = null;
    setSelected(answer);
  }

  function next() {
    setIndex(index + 1);
    setSelected("");
    setResult(null);
    setShowSource(null);
    attempt.current = null;
  }

  return <Dialog title={quiz?.title ?? "Kvíz"} close={close} wide>
    {error && !question && <StatusNotice error>{error}</StatusNotice>}
    {!quiz && !error && <StatusNotice>Načítavam otázky.</StatusNotice>}
    {finished && <div className="quiz-complete">
      <div className="completion-icon"><GraduationCap size={34} /></div>
      <h3>Kvíz dokončený</h3>
      <strong className="completion-score">{formatPercent(totalPoints * 50 / length)}</strong>
      <p className="muted">{plural(length, "zodpovedaná otázka", "zodpovedané otázky", "zodpovedaných otázok")}.
        Výsledky podtém boli aktualizované.</p>
      <div className="dialog-actions">
        {openPdf && <button className="button secondary" onClick={openPdf}><FileText size={16} />PDF s výsledkami</button>}
        <button className="button primary" onClick={close}>Späť na výsledky <ArrowRight size={16} /></button>
      </div>
    </div>}
    {question && <form className="quiz-form" onSubmit={submit}>
      <div className="quiz-status">
        <span>{question.subtopic}</span><span>Otázka {index + 1} z {length}</span>
      </div>
      <div className="quiz-meter" aria-hidden="true"><span style={{ width: `${(index + (result ? 1 : 0)) * 100 / length}%` }} /></div>
      <div className="quiz-question">
        <span className="quiz-mode"><CircleHelp size={15} />{question.kind === "CHOICE" ? "Vyber jednu možnosť" : "Odpovedz vlastnými slovami"}</span>
        <h3>{question.prompt}</h3>
      </div>
      <QuizAnswerInput question={question} selected={selected} select={select} disabled={busy || !!result} />
      {error && <StatusNotice error>{error}</StatusNotice>}
      {result && <div className={`feedback feedback-${result.halfPoints}`} role="status">
        <div className="feedback-title"><strong>{result.feedback}</strong><span>{result.halfPoints / 2} / 1 b</span></div>
        <div><strong>{question.kind === "OPEN" ? "Vzorová odpoveď" : "Správna možnosť"}</strong><p>{result.modelAnswer}</p></div>
        <p>{result.explanation}</p>
        {material.sample && question.kind === "OPEN" && <p className="small-text muted">Ukážkové hodnotenie podľa kľúčových slov.</p>}
        <Sources material={material} sources={result.sources} open={(source) => setShowSource(source)} />
        {showSource && <SourceExcerpt key={showSource.id} material={material} source={showSource} />}
      </div>}
      <div className="dialog-actions">
        {result
          ? <button className="button primary" type="button" onClick={next}>
            {index + 1 === length ? "Zobraziť výsledok" : "Ďalšia otázka"}<ArrowRight size={16} />
          </button>
          : <button className="button primary" disabled={!selected.trim() || busy}>
            {busy ? <LoaderCircle size={17} className="spin" /> : <BookOpen size={16} />}
            {busy ? "Vyhodnocujem…" : "Vyhodnotiť odpoveď"}
          </button>}
      </div>
    </form>}
  </Dialog>;
}
