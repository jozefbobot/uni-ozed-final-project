import { ArrowLeft, ArrowRight, ChevronRight, ClipboardList, Clock3, Play, RotateCw, Trash2 } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import { api, errorMessage } from "./api";
import type { ExamDetail, ExamMaterial, ExamRun, ExamSummary, Folder } from "./api";
import { FileIcon, plural, QuizAnswerInput, StatusNotice } from "./components";
import { DeleteDialog } from "./dialogs";
import { examDate, ExamResult, examScore } from "./ExamResult";

export function ExamPage({ active, folders, configured }: {
  active: boolean; folders: Folder[]; configured: boolean;
}) {
  const [materials, setMaterials] = useState<ExamMaterial[] | null>(null);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [count, setCount] = useState<string | null>(null);
  const [minutes, setMinutes] = useState("");
  const [run, setRun] = useState<ExamRun | null>(null);
  const [history, setHistory] = useState<ExamSummary[] | null>(null);
  const [result, setResult] = useState<{ detail: ExamDetail; gradeOnOpen: boolean } | null>(null);
  const [openingId, setOpeningId] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<ExamSummary | null>(null);
  const [busy, setBusy] = useState(false);
  const [catalogRevision, setCatalogRevision] = useState(0);
  const [catalogError, setCatalogError] = useState("");
  const [historyError, setHistoryError] = useState("");
  const [startError, setStartError] = useState("");

  useEffect(() => {
    if (!active || run || result) return;
    let current = true;
    setCatalogError("");
    setHistoryError("");
    api.examMaterials().then((items) => {
      if (!current) return;
      setMaterials(items);
      setSelectedIds((ids) => ids.filter((id) => items.some((item) => item.id === id)));
    }).catch((failure) => {
      if (current) setCatalogError(errorMessage(failure));
    });
    api.examHistory().then((items) => {
      if (current) setHistory(items);
    }).catch((failure) => {
      if (current) setHistoryError(errorMessage(failure));
    });
    return () => { current = false; };
  }, [active, run, result, catalogRevision]);

  const selected = materials?.filter((item) => selectedIds.includes(item.id)) ?? [];
  const available = selected.reduce((sum, item) => sum + item.questionCount, 0);
  const defaultCount = Math.min(available, Math.max(10, selected.length));
  const requested = count ?? (available ? String(defaultCount) : "");
  const questionCount = Number(requested);
  const timeLimit = minutes === "" ? null : Number(minutes);
  const valid = selected.length > 0 && Number.isInteger(questionCount)
    && questionCount >= selected.length && questionCount <= available
    && (timeLimit === null || (Number.isSafeInteger(timeLimit) && timeLimit >= 1));

  function toggle(id: string) {
    setStartError("");
    setSelectedIds((ids) => ids.includes(id) ? ids.filter((item) => item !== id) : [...ids, id]);
  }

  async function start(event: FormEvent) {
    event.preventDefault();
    if (!valid || busy) return;
    setBusy(true);
    setStartError("");
    try {
      setRun(await api.startExam(selected.map((item) => item.id), questionCount, timeLimit));
    } catch (failure) {
      setStartError(errorMessage(failure));
      setCatalogRevision((value) => value + 1);
    } finally {
      setBusy(false);
    }
  }

  async function open(id: string) {
    if (openingId || busy) return;
    setOpeningId(id);
    setHistoryError("");
    try { setResult({ detail: await api.exam(id), gradeOnOpen: false }); }
    catch (failure) { setHistoryError(errorMessage(failure)); }
    finally { setOpeningId(null); }
  }

  async function remove(id: string) {
    await api.deleteExam(id);
    setHistory((items) => items?.filter((item) => item.id !== id) ?? null);
    setDeleting(null);
    setCatalogRevision((value) => value + 1);
  }

  function handedIn(detail: ExamDetail) {
    setRun(null);
    setResult({ detail, gradeOnOpen: true });
  }

  return <section className="exam-page" hidden={!active}>
    <div className="page-heading">
      <div className="page-identity"><span className="heading-icon"><ClipboardList size={28} strokeWidth={1.8} /></span>
        <div><h1>Simulácia skúšky</h1>
          {!run && !result && <p>Vyber podklady. Odpovede sa vyhodnotia po odovzdaní.</p>}</div>
      </div>
    </div>
    {result ? <ExamResult key={result.detail.summary.id} initial={result.detail} gradeOnOpen={result.gradeOnOpen}
      close={() => setResult(null)} /> : run ? <ExamSession key={run.id} run={run} onSubmitted={handedIn} /> : <>
      {catalogError && <StatusNotice error>{catalogError} <button type="button" className="text-button"
        onClick={() => setCatalogRevision((value) => value + 1)}>Načítať znova</button></StatusNotice>}
      {!materials && !catalogError && <StatusNotice>Načítavam podklady na skúšku.</StatusNotice>}
      {materials?.length === 0 && <div className="empty panel">
        <h2>Pridaj podklad na skúšku</h2><p className="muted">Na simuláciu potrebuješ podklad s pripravenými otázkami.</p>
        <a className="button secondary" href="#/">Otvoriť študovňu</a>
      </div>}
      {!!materials?.length && <form className="exam-setup" onSubmit={start}>
        <fieldset className="exam-panel panel" aria-labelledby="exam-materials-title" disabled={busy}>
          <h2 id="exam-materials-title">Podklady na skúšku</h2>
          {folders.map((folder) => {
            const items = materials.filter((item) => item.folderId === folder.id);
            return items.length > 0 && <div className="exam-material-group" key={folder.id}>
              <h3>{folder.name}</h3>
              {items.map((item) => <label key={item.id} className="exam-material">
                <input type="checkbox" checked={selectedIds.includes(item.id)} onChange={() => toggle(item.id)} />
                <FileIcon type={item.type} />
                <span><strong>{item.fileName}</strong>
                  <small>{plural(item.questionCount, "otázka", "otázky", "otázok")}</small></span>
              </label>)}
            </div>;
          })}
          {!configured && <p className="muted small-text">V ukážkovom režime sú dostupné otázky s hodnotením bez API kľúča.</p>}
        </fieldset>
        <fieldset className="exam-panel panel" aria-labelledby="exam-settings-title" disabled={busy}>
          <h2 id="exam-settings-title">Nastavenia</h2>
          <label className="field">Počet otázok
            <input type="number" step={1} min={Math.max(1, selected.length)} max={available || undefined}
              value={requested} onChange={(event) => setCount(event.target.value)} disabled={available === 0} required
              aria-describedby="exam-question-range" />
          </label>
          <p className="muted small-text" id="exam-question-range">{available
            ? `Dostupných ${available}. Aspoň jedna otázka z každého vybraného podkladu.`
            : "Najprv vyber podklady."}</p>
          <label className="field">Časový limit v minútach
            <input type="number" min={1} step={1} value={minutes} onChange={(event) => setMinutes(event.target.value)}
              placeholder="Bez limitu" />
          </label>
          {startError && <StatusNotice error>{startError}</StatusNotice>}
          <button className="button primary" disabled={!valid || busy || openingId !== null}><Play size={16} />
            {busy ? "Pripravujem skúšku…" : "Spustiť skúšku"}</button>
        </fieldset>
      </form>}
      <section className="panel exam-panel" aria-labelledby="exam-history-title">
        <h2 id="exam-history-title">História skúšok</h2>
        {historyError && <StatusNotice error>{historyError} <button type="button" className="text-button"
          onClick={() => setCatalogRevision((value) => value + 1)}>Načítať znova</button></StatusNotice>}
        {!history && !historyError && <StatusNotice>Načítavam výsledky skúšok.</StatusNotice>}
        {history?.length === 0 && <p className="muted small-text">Zatiaľ nemáš odovzdané skúšky.</p>}
        {history?.map((item) => <div className="exam-history-row" key={item.id}>
          <button type="button" className="exam-history-open" onClick={() => void open(item.id)}
            disabled={openingId !== null || busy}>
            <span><strong>{item.materialNames.join(", ")}</strong>
              <small>{examDate(item)} · {plural(item.questionCount, "otázka", "otázky", "otázok")}</small></span>
            <strong className="exam-history-score">{openingId === item.id ? "Načítavam…" : examScore(item)}</strong>
            <ChevronRight size={16} />
          </button>
          <button type="button" className="icon-button danger-icon" onClick={() => setDeleting(item)}
            aria-label={`Odstrániť výsledok skúšky z ${examDate(item)}`} title="Odstrániť výsledok skúšky">
            <Trash2 size={17} />
          </button>
        </div>)}
      </section>
    </>}
    {active && deleting && <DeleteDialog title="Odstrániť výsledok skúšky?"
      name={deleting.materialNames.join(", ")} description="Odstránia sa aj odpovede a hodnotenie tejto skúšky."
      remove={() => remove(deleting.id)} close={() => setDeleting(null)} />}
  </section>;
}

function secondsRemaining(deadline: number | null) {
  return deadline === null ? null : Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
}

function formatTime(seconds: number) {
  const minutes = Math.floor(seconds / 60).toString().padStart(2, "0");
  return `${minutes}:${String(seconds % 60).padStart(2, "0")}`;
}

function ExamSession({ run, onSubmitted }: {
  run: ExamRun; onSubmitted: (exam: ExamDetail) => void;
}) {
  const { questions, deadline } = run;
  const [index, setIndex] = useState(0);
  const [answers, setAnswers] = useState(() => questions.map(() => ""));
  const [phase, setPhase] = useState<"answering" | "submitting" | "failed">("answering");
  const [remaining, setRemaining] = useState(() => secondsRemaining(deadline));
  const [error, setError] = useState("");
  const submitting = useRef(false);
  const answered = answers.filter((answer) => answer.trim()).length;

  useEffect(() => {
    if (deadline === null || phase !== "answering") return;
    const tick = () => setRemaining(secondsRemaining(deadline));
    tick();
    const timer = setInterval(tick, 250);
    return () => clearInterval(timer);
  }, [deadline, phase]);

  useEffect(() => {
    if (phase === "answering" && remaining === 0) void submit();
  }, [phase, remaining]);

  async function submit() {
    if (submitting.current) return;
    submitting.current = true;
    setPhase("submitting");
    setError("");
    try {
      onSubmitted(await api.submitExam(run.id, answers));
    } catch (failure) {
      setError(errorMessage(failure));
      setPhase("failed");
    } finally {
      submitting.current = false;
    }
  }

  function select(answer: string) {
    if (secondsRemaining(deadline) === 0) {
      setRemaining(0);
      return;
    }
    setAnswers((previous) => previous.map((value, position) => position === index ? answer : value));
  }

  if (phase !== "answering") return <section className="exam-panel panel">
    <h2>Odovzdanie skúšky</h2>
    {phase === "submitting" ? <StatusNotice>Ukladám odpovede.</StatusNotice> : <>
      <StatusNotice error>{error}</StatusNotice>
      <button type="button" className="button primary" onClick={() => void submit()}><RotateCw size={16} />Odovzdať znova</button>
    </>}
  </section>;

  const item = questions[index];
  return <div className="exam-taking">
    <section className="exam-panel panel" aria-label="Otázka">
      <div className="quiz-status">
        <span>Otázka {index + 1} z {questions.length}</span>
        {remaining !== null && <span className={`exam-timer ${remaining < 60 ? "exam-timer-low" : ""}`} role="timer"
          aria-label="Zostávajúci čas"><Clock3 size={15} />{formatTime(remaining)}</span>}
      </div>
      <div className="quiz-question">
        <span className="quiz-mode">{item.fileName} · {item.question.subtopic}</span>
        <h2>{item.question.prompt}</h2>
      </div>
      <QuizAnswerInput key={index} question={item.question} selected={answers[index]} select={select} disabled={remaining === 0} />
      <div className="exam-actions">
        <button type="button" className="button secondary" onClick={() => setIndex(index - 1)} disabled={index === 0}>
          <ArrowLeft size={16} />Predošlá
        </button>
        <button type="button" className="button secondary" onClick={() => setIndex(index + 1)} disabled={index + 1 === questions.length}>
          Ďalšia<ArrowRight size={16} />
        </button>
      </div>
    </section>
    <section className="exam-panel panel" aria-label="Prehľad otázok">
      <h2>Otázky</h2>
      <p className="muted small-text">Zodpovedaných {answered} z {questions.length}</p>
      <div className="exam-question-list">
        {answers.map((answer, position) => <button type="button" key={position}
          className={`exam-question-number ${answer.trim() ? "answered" : ""}`}
          aria-current={index === position ? "step" : undefined}
          aria-label={`Otázka ${position + 1}, ${answer.trim() ? "zodpovedaná" : "bez odpovede"}`}
          onClick={() => setIndex(position)}>{position + 1}</button>)}
      </div>
      <button type="button" className="button primary" onClick={() => void submit()}>Odovzdať skúšku</button>
    </section>
  </div>;
}
