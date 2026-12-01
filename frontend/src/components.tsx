import { AlertCircle, ExternalLink, FileText, LoaderCircle, Presentation, X } from "lucide-react";
import { useEffect, useRef } from "react";
import type { CSSProperties, ReactNode } from "react";
import { api } from "./api";
import type { Band, Material, MaterialType, Progress, Scale, SourceLabel } from "./api";

const percentFormatter = new Intl.NumberFormat("sk-SK", { maximumFractionDigits: 2 });
const numberFormatter = new Intl.NumberFormat("sk-SK", { maximumFractionDigits: 1 });

export function formatPercent(percent: number) {
  return `${percentFormatter.format(Math.floor(percent * 100 + 1e-10) / 100)} %`;
}

export function plural(count: number, one: string, few: string, many: string) {
  return `${count} ${count === 1 ? one : count >= 2 && count <= 4 ? few : many}`;
}

export function bandAt(scale: Scale, percent: number) {
  return scale.bands.reduce((selected, band) => percent >= band.min ? band : selected, scale.bands[0]);
}

export function bandRange(band: Band, next?: Band) {
  if (!next && band.min === 100) return "100 %";
  return next ? `${band.min} až menej ako ${next.min} %` : `${band.min} až 100 %`;
}

export function formatSize(bytes: number) {
  return bytes >= 1024 * 1024
    ? `${numberFormatter.format(bytes / (1024 * 1024))} MB`
    : `${numberFormatter.format(Math.max(1, bytes / 1024))} kB`;
}

export const typeLabels: Record<MaterialType, string> = { PDF: "PDF", WORD: "DOCX", PRESENTATION: "PPTX" };

export function FileIcon({ type, large = false }: { type: MaterialType; large?: boolean }) {
  const Icon = type === "PRESENTATION" ? Presentation : FileText;
  return <span className={`file-icon ${type.toLowerCase()} ${large ? "large" : ""}`} aria-hidden="true">
    <Icon size={large ? 30 : 21} strokeWidth={1.8} />
  </span>;
}

export function Score({ progress, scale, size = "normal", label }: {
  progress: Progress; scale: Scale; size?: "normal" | "small" | "large"; label?: string;
}) {
  const percent = progress.percent;
  const band = percent === null ? null : bandAt(scale, percent);
  const color = band?.color ?? "#AEB5C5";
  const preliminary = progress.verified < progress.total && percent !== null;
  return <div className={`score score-${size}`} style={{ "--meter-color": color } as CSSProperties}>
    <div className="score-value">
      {label && <span className="label">{label}</span>}
      <span className={percent === null ? "score-empty" : "score-number"}>
        {percent === null ? "Čaká na overenie" : formatPercent(percent)}
      </span>
      {band?.label && <span className="grade">{band.label}</span>}
      {preliminary && size !== "small" && <span className="preliminary">Predbežné</span>}
    </div>
    <div className="meter" role="progressbar" aria-label={label || "Zvládnutie učiva"}
      aria-valuenow={percent ?? undefined} aria-valuetext={percent === null ? "Čaká na overenie" : formatPercent(percent)}>
      <span style={{ width: `${percent ?? 0}%` }} />
    </div>
  </div>;
}

export function StatusNotice({ children, error = false }: { children: ReactNode; error?: boolean }) {
  return <div className={`notice ${error ? "notice-error" : ""}`} role={error ? "alert" : "status"}>
    {error ? <AlertCircle size={18} /> : <LoaderCircle size={18} className="spin" />}
    <div>{children}</div>
  </div>;
}

export function Dialog({ title, children, close, wide = false }: {
  title: string; children: ReactNode; close: () => void; wide?: boolean;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const node = dialog.current;
    node?.showModal();
    return () => node?.close();
  }, []);
  return <dialog ref={dialog} className={`dialog ${wide ? "dialog-wide" : ""}`}
    aria-labelledby="dialog-title" onCancel={(event) => { event.preventDefault(); close(); }}
    onClick={(event) => { if (event.target === event.currentTarget) close(); }}>
    <div className="dialog-inner">
      <div className="dialog-header">
        <h2 id="dialog-title">{title}</h2>
        <button type="button" className="icon-button" aria-label="Zavrieť" onClick={close}><X size={20} /></button>
      </div>
      {children}
    </div>
  </dialog>;
}

export function Sources({ material, sources, open, limit = 0 }: {
  material: Material; sources: SourceLabel[]; open: (source: SourceLabel) => void; limit?: number;
}) {
  const locations = new Map<number, SourceLabel>();
  for (const source of sources) {
    if (!locations.has(source.position)) locations.set(source.position, source);
  }
  const unique = Array.from(locations.values());
  const visible = limit ? unique.slice(0, limit) : unique;
  return <div className="source-chips">
    {visible.map((source) => material.type === "PDF"
      ? <a href={api.file(material.id, source.position)} key={source.id} target="_blank" rel="noreferrer"
        className="source-chip" title={`${material.fileName} · ${source.label}`}>
        {source.label}<ExternalLink size={12} />
      </a>
      : <button type="button" key={source.id} className="source-chip" onClick={() => open(source)}>{source.label}</button>)}
    {visible.length < unique.length && <span className="source-more">+{unique.length - visible.length}</span>}
  </div>;
}
