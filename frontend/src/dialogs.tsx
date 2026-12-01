import {
  ArrowRight, BookOpen, Check, CircleHelp, FilePlus2, FileText, GraduationCap, LoaderCircle, Plus, Trash2, Upload,
} from "lucide-react";
import { useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import { api, errorMessage } from "./api";
import type { AnswerResult, Band, Folder, Material, ModelStatus, Quiz, Scale, Source, SourceLabel } from "./api";
import { Dialog, formatPercent, formatSize, Sources, StatusNotice, plural } from "./components";

export function FolderDialog({ folder, scales, close, saved }: {
  folder?: Folder; scales: Scale[]; close: () => void; saved: (folder: Folder) => void;
}) {
  const [name, setName] = useState(folder?.name ?? "");
  const [scale, setScale] = useState(folder?.scaleId ?? scales[0]?.id ?? "standard");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError("");
    try {
      saved(await api.saveFolder(name, scale, folder?.id));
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
      saved(await api.upload(folder.id, file, useImages));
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
  material: Material; source: SourceLabel; close: () => void;
}) {
  return <Dialog title={source.label} close={close} wide>
    <p className="muted small-text">{material.fileName}</p>
    <SourceExcerpt material={material} source={source} />
    <div className="dialog-actions"><a className="button secondary" href={api.file(material.id)}>Stiahnuť originál</a></div>
  </Dialog>;
}

function SourceExcerpt({ material, source }: { material: Material; source: SourceLabel }) {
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

export function QuizDialog({ material, topic, subtopic, close, onAnswer }: {
  material: Material; topic?: string; subtopic?: string; close: () => void; onAnswer: () => void;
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
      <button className="button primary" onClick={close}>Späť na výsledky <ArrowRight size={16} /></button>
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
      {question.kind === "CHOICE"
        ? <fieldset className="options" disabled={busy || !!result}>
          <legend className="sr-only">Možnosti odpovede</legend>
          {question.options.map((option, optionIndex) => <label key={optionIndex}
            className={`option ${selected === String(optionIndex) ? "selected" : ""}`}>
            <input type="radio" name="answer" checked={selected === String(optionIndex)} onChange={() => select(String(optionIndex))} />
            <span className="option-key">{String.fromCharCode(65 + optionIndex)}</span><span>{option}</span>
            {selected === String(optionIndex) && <Check size={17} className="option-check" />}
          </label>)}
        </fieldset>
        : <label className="field sr-caption">Tvoja odpoveď
          <textarea value={selected} onChange={(event) => select(event.target.value)} maxLength={4000}
            placeholder="Napíš stručnú odpoveď…" rows={4} disabled={busy || !!result} />
        </label>}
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
