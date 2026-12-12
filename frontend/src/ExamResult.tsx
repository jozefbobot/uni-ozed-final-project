import { ArrowLeft, GraduationCap, RotateCw } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { api, errorMessage } from "./api";
import type { ExamDetail, ExamSummary } from "./api";
import { formatPercent, StatusNotice } from "./components";

const dateFormat = new Intl.DateTimeFormat("sk-SK", { dateStyle: "medium", timeStyle: "short" });

export function examDate(summary: ExamSummary) {
  return dateFormat.format(summary.submittedAt);
}

export function examScore(summary: ExamSummary) {
  return summary.gradedCount === summary.answeredCount
    ? formatPercent(summary.halfPoints * 50 / summary.questionCount)
    : "Čaká na vyhodnotenie";
}

export function ExamResult({ initial, gradeOnOpen, close }: {
  initial: ExamDetail; gradeOnOpen: boolean; close: () => void;
}) {
  const [detail, setDetail] = useState(initial);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const grading = useRef(false);
  const started = useRef(false);
  const { summary, questions } = detail;
  const complete = summary.gradedCount === summary.answeredCount;
  const timedOut = summary.deadline !== null && summary.deadline <= summary.submittedAt;

  useEffect(() => {
    if (gradeOnOpen && !started.current && !complete) {
      started.current = true;
      void grade();
    }
  }, [gradeOnOpen, complete]);

  async function grade() {
    if (grading.current || complete) return;
    grading.current = true;
    setBusy(true);
    setError("");

    const pending = questions.flatMap((item, index) => item.answer && !item.mark ? [index] : []);
    let updated = [...questions];
    let firstError = "";
    for (let offset = 0; offset < pending.length; offset += 3) {
      const batch = pending.slice(offset, offset + 3);
      const results = await Promise.allSettled(batch.map((position) => api.gradeExamQuestion(summary.id, position)));
      updated = [...updated];
      results.forEach((result, index) => {
        const position = batch[index];
        if (result.status === "fulfilled") updated[position] = { ...updated[position], mark: result.value };
        else if (!firstError) firstError = errorMessage(result.reason);
      });
      setDetail({
        summary: {
          ...summary,
          gradedCount: updated.filter((item) => item.mark !== null).length,
          halfPoints: updated.reduce((sum, item) => sum + (item.mark?.halfPoints ?? 0), 0),
        },
        questions: updated,
      });
    }
    setError(firstError);
    setBusy(false);
    grading.current = false;
  }

  return <div className="exam-results">
    <section className="panel quiz-complete">
      <div className="completion-icon"><GraduationCap size={34} /></div>
      <h2>Výsledok skúšky</h2>
      <p className="muted">{examDate(summary)} · {summary.materialNames.join(", ")}</p>
      {complete && <strong className="completion-score">{examScore(summary)}</strong>}
      {timedOut && <p className="muted">Skúška sa odovzdala po uplynutí času.</p>}
      <p className="muted">{complete && `${(summary.halfPoints / 2).toLocaleString("sk-SK")} z ${summary.questionCount} bodov · `}
        zodpovedaných {summary.answeredCount} z {summary.questionCount}</p>
      {busy && <StatusNotice>Vyhodnocujem odpovede. Hotových {summary.gradedCount} z {summary.answeredCount}.</StatusNotice>}
      {error && <StatusNotice error>{error}</StatusNotice>}
      <div className="exam-actions">
        <button type="button" className="button secondary" onClick={close} disabled={busy}>
          <ArrowLeft size={16} />Späť na skúšky
        </button>
        {!complete && <button type="button" className="button primary" onClick={() => void grade()} disabled={busy}>
          <RotateCw size={16} />Dokončiť vyhodnotenie
        </button>}
      </div>
    </section>
    <section className="panel exam-panel" aria-label="Vyhodnotenie odpovedí">
      <h2>Vyhodnotenie odpovedí</h2>
      {questions.map((item, position) => {
        const { question, fileName } = item.question;
        const { answer, mark } = item;
        const studentAnswer = question.kind === "CHOICE" ? question.options[Number(answer)] : answer;
        const points = mark ? `${(mark.halfPoints / 2).toLocaleString("sk-SK")} / 1 b`
          : answer ? "Čaká na vyhodnotenie" : "Bez odpovede";
        return <details className="exam-review" key={position}>
          <summary><span>{position + 1}. {question.prompt}</span>
            <strong className={`exam-points ${mark ? `feedback-${mark.halfPoints}` : "exam-points-pending"}`}>{points}</strong>
          </summary>
          <div className="exam-review-body">
            <p className="muted small-text">{fileName} · {question.subtopic}</p>
            {answer && <div><strong>Tvoja odpoveď</strong><p>{studentAnswer}</p></div>}
            <div className={`feedback ${mark ? `feedback-${mark.halfPoints}` : "exam-points-pending"}`}>
              {mark && <strong>{mark.feedback}</strong>}
              <div><strong>{question.kind === "OPEN" ? "Vzorová odpoveď" : "Správna možnosť"}</strong><p>{item.modelAnswer}</p></div>
              <p>{item.explanation}</p>
              {item.sources.map((source) => <details className="exam-source" key={source.id}>
                <summary>{source.label}</summary>
                <div className="excerpt">{source.text || "Tu sa v pôvodnom podklade nachádza obrázok."}</div>
              </details>)}
            </div>
          </div>
        </details>;
      })}
    </section>
  </div>;
}
