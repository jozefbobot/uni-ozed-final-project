import {
  ArrowUpRight, BookOpenText, ChevronRight, CircleCheck, CircleHelp, ClipboardList, FilePlus2, FileText,
  Folder as FolderIcon, FolderOpen, GraduationCap, ListChecks, LoaderCircle, Menu, PanelLeftClose, PanelLeftOpen, Play, Plus,
  RotateCw, Settings2, SlidersHorizontal, Trash2, Upload, X,
} from "lucide-react";
import { useEffect, useState } from "react";
import { api, errorMessage } from "./api";
import type { Folder, FolderOverview, Material, MaterialDetail, MaterialReference, Scale, SourceLabel, Workspace } from "./api";
import { bandRange, FileIcon, formatPercent, formatSize, plural, Score, ScoreHistory, Sources, StatusNotice, typeLabels } from "./components";
import { DeleteDialog, FolderDialog, QuizDialog, ResultsPdfDialog, ScaleDialog, SourceDialog, UploadDialog } from "./dialogs";
import { ExamPage } from "./ExamPage";

type Route = { kind: "home" | "scale" | "exam" } | { kind: "folder" | "material"; id: string };
type Loaded = { kind: "folder"; id: string; data: FolderOverview } |
  { kind: "material"; id: string; data: MaterialDetail };
type Modal = { kind: "folder"; folder?: Folder } | { kind: "upload"; folder: Folder } | { kind: "scale" } |
  { kind: "quiz"; material: Material; topic?: string; subtopic?: string } |
  { kind: "delete-folder"; folder: Folder } | { kind: "delete-material"; material: Material } |
  { kind: "results-pdf"; material: Material } |
  { kind: "source"; material: MaterialReference; source: SourceLabel };

function currentRoute(): Route {
  const [kind, id] = window.location.hash.replace(/^#\/?/, "").split("/");
  if (kind === "stupnice") return { kind: "scale" };
  if (kind === "skuska") return { kind: "exam" };
  if ((kind === "zlozka" || kind === "podklad") && id) {
    try { return { kind: kind === "zlozka" ? "folder" : "material", id: decodeURIComponent(id) }; }
    catch { return { kind: "home" }; }
  }
  return { kind: "home" };
}

const folderLink = (id: string) => `#/zlozka/${encodeURIComponent(id)}`;
const materialLink = (id: string) => `#/podklad/${encodeURIComponent(id)}`;
const processing = (material: Material) => material.state === "QUEUED" || material.state === "PROCESSING";

export function App() {
  const [workspace, setWorkspace] = useState<Workspace | null>(null);
  const [route, setRoute] = useState<Route>(currentRoute);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [loadError, setLoadError] = useState("");
  const [workspaceError, setWorkspaceError] = useState("");
  const [revision, setRevision] = useState(0);
  const [modal, setModal] = useState<Modal | null>(null);
  const [mobileMenu, setMobileMenu] = useState(false);
  const [sidebarCompact, setSidebarCompact] = useState(false);

  const refresh = () => setRevision((value) => value + 1);
  const close = () => setModal(null);

  async function loadWorkspace() {
    setWorkspaceError("");
    try { setWorkspace(await api.workspace()); }
    catch (failure) { setWorkspaceError(errorMessage(failure)); }
  }

  useEffect(() => { void loadWorkspace(); }, []);
  useEffect(() => {
    const changed = () => {
      setRoute(currentRoute());
      setModal(null);
      setMobileMenu(false);
    };
    window.addEventListener("hashchange", changed);
    return () => window.removeEventListener("hashchange", changed);
  }, []);

  const folderId = route.kind === "folder" ? route.id
    : route.kind === "home" ? workspace?.folders[0]?.id ?? "" : "";
  const materialId = route.kind === "material" ? route.id : "";

  useEffect(() => {
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    setLoadError("");
    if (!folderId && !materialId) {
      setLoaded(null);
      return;
    }

    async function read() {
      try {
        if (materialId) {
          const data = await api.material(materialId);
          if (!active) return;
          setLoaded({ kind: "material", id: materialId, data });
          if (processing(data.material)) timer = setTimeout(read, 1400);
        } else {
          const data = await api.folder(folderId);
          if (!active) return;
          setLoaded({ kind: "folder", id: folderId, data });
          if (data.materials.some(processing)) timer = setTimeout(read, 1600);
        }
      } catch (failure) {
        if (active) setLoadError(errorMessage(failure));
      }
    }
    void read();
    return () => { active = false; clearTimeout(timer); };
  }, [folderId, materialId, revision]);

  const detail = loaded?.kind === "material" && loaded.id === materialId ? loaded.data : null;
  const canExportPdf = detail?.material.state === "READY" && detail.material.progress.answered > 0
    && detail.topics.every((topic) => topic.subtopics.every((leaf) => leaf.progress.answered === leaf.questionCount));
  const folder = loaded?.kind === "folder" && loaded.id === folderId ? loaded.data : null;
  const selectedFolder = detail?.folder ?? folder?.folder ?? workspace?.folders.find((item) => item.id === folderId);
  const scale = workspace?.scales.find((item) => item.id === selectedFolder?.scaleId) ?? workspace?.scales[0];
  const showEmpty = workspace && !workspace.folders.length && route.kind === "home";

  async function savedFolder(saved: Folder) {
    close();
    await loadWorkspace();
    if (route.kind !== "material" || detail?.folder.id !== saved.id) window.location.hash = folderLink(saved.id);
    refresh();
  }

  async function savedScale() {
    close();
    await loadWorkspace();
  }

  function uploaded(material: Material) {
    close();
    window.location.hash = materialLink(material.id);
    refresh();
  }

  async function removeFolder(folder: Folder) {
    await api.deleteFolder(folder.id);
    setWorkspace((previous) => previous
      ? { ...previous, folders: previous.folders.filter((item) => item.id !== folder.id) } : previous);
    close();
    window.location.hash = "#/";
    refresh();
  }

  async function removeMaterial(material: Material) {
    await api.deleteMaterial(material.id);
    close();
    if (materialId === material.id) window.location.hash = folderLink(material.folderId);
    refresh();
  }

  const openQuiz = (material: Material, topic?: string, subtopic?: string) =>
    setModal({ kind: "quiz", material, topic, subtopic });
  const openSource = (material: MaterialReference, source: SourceLabel) => setModal({ kind: "source", material, source });
  const openPdf = (material: Material) => setModal({ kind: "results-pdf", material });
  const confirmMaterialDeletion = (material: Material) => setModal({ kind: "delete-material", material });
  const sidebarLabel = sidebarCompact ? "Rozbaliť bočný panel" : "Zminimalizovať bočný panel";

  return <div className={`shell ${sidebarCompact ? "compact-sidebar" : ""}`}>
    {mobileMenu && <button className="mobile-backdrop" aria-label="Zavrieť navigáciu" onClick={() => setMobileMenu(false)} />}
    <aside id="main-sidebar" className={`sidebar ${mobileMenu ? "sidebar-open" : ""}`} aria-label="Hlavná navigácia">
      <a className="brand" href="#/" aria-label="StudyBuddy" onClick={() => setMobileMenu(false)}>
        <span className="brand-icon"><BookOpenText size={22} strokeWidth={2} /></span>
        <span>Study<span className="brand-accent">Buddy</span></span>
      </a>
      <button className="mobile-close icon-button" aria-label="Zavrieť navigáciu" onClick={() => setMobileMenu(false)}><X size={20} /></button>
      <div className="nav-section">
        <div className="nav-heading"><span>Zložky</span><button className="icon-button" aria-label="Nová zložka" title="Nová zložka"
          onClick={() => { setMobileMenu(false); setModal({ kind: "folder" }); }}><Plus size={17} /></button></div>
        <nav className="folder-nav" aria-label="Zložky">
          {workspace?.folders.map((item) => {
            const active = selectedFolder?.id === item.id && route.kind !== "scale";
            return <a className={`nav-link ${active ? "current" : ""}`} key={item.id} href={folderLink(item.id)}
              aria-label={item.name} title={item.name}
              aria-current={active ? "page" : undefined} onClick={() => setMobileMenu(false)}>
              {active ? <FolderOpen size={18} /> : <FolderIcon size={18} />}
              <span>{item.name}</span>{active && <ChevronRight className="nav-chevron" size={15} />}
            </a>;
          })}
        </nav>
      </div>
      <div className="sidebar-bottom">
        <a href="#/skuska" className={`nav-link ${route.kind === "exam" ? "current" : ""}`}
          aria-label="Simulácia skúšky" title="Simulácia skúšky" aria-current={route.kind === "exam" ? "page" : undefined}
          onClick={() => setMobileMenu(false)}>
          <ClipboardList size={18} /><span>Simulácia skúšky</span>
        </a>
        <a href="#/stupnice" className={`nav-link ${route.kind === "scale" ? "current" : ""}`}
          aria-label="Stupnice hodnotenia" title="Stupnice hodnotenia"
          aria-current={route.kind === "scale" ? "page" : undefined} onClick={() => setMobileMenu(false)}>
          <SlidersHorizontal size={18} /><span>Stupnice hodnotenia</span>
        </a>
        {workspace && <div className="model-status">
          <span className={`model-dot ${workspace.model.configured ? "configured" : ""}`} />
          <div><strong>{workspace.model.configured ? workspace.model.provider === "openai" ? "OpenAI" : "Lokálny model" : "Ukážkový režim"}</strong>
            <span>{workspace.model.configured ? workspace.model.model : "Čaká na API kľúč"}</span></div>
        </div>}
      </div>
    </aside>
    <div className="workspace">
      <header className="topbar">
        <button className="icon-button mobile-toggle" aria-label="Otvoriť navigáciu" aria-controls="main-sidebar"
          aria-expanded={mobileMenu} onClick={() => setMobileMenu(true)}><Menu size={22} /></button>
        <button className="icon-button sidebar-toggle" aria-label={sidebarLabel} title={sidebarLabel} aria-controls="main-sidebar"
          aria-expanded={!sidebarCompact} onClick={() => setSidebarCompact(!sidebarCompact)}>
          {sidebarCompact ? <PanelLeftOpen size={19} /> : <PanelLeftClose size={19} />}
        </button>
        <div className="breadcrumbs">
          <a href="#/" className="breadcrumb-home"><BookOpenText size={16} /><span>Moja študovňa</span></a>
          {selectedFolder && route.kind !== "scale" && <>
            <ChevronRight size={14} />
            {detail ? <a href={folderLink(selectedFolder.id)}>{selectedFolder.name}</a> : <strong>{selectedFolder.name}</strong>}
          </>}
          {detail && <><ChevronRight size={14} /><strong>Výsledky podkladu</strong></>}
          {route.kind === "exam" && <><ChevronRight size={14} /><strong>Simulácia skúšky</strong></>}
          {route.kind === "scale" && <><ChevronRight size={14} /><strong>Stupnice</strong></>}
        </div>
      </header>
      <main className="content">
        {workspaceError && <StatusNotice error>{workspaceError} <button className="text-button" onClick={loadWorkspace}>Načítať znova</button></StatusNotice>}
        {!workspace && !workspaceError && <StatusNotice>Načítavam študovňu.</StatusNotice>}
        {loadError && <StatusNotice error>{loadError} <button className="text-button" onClick={refresh}>Načítať znova</button></StatusNotice>}
        {workspace && <ExamPage active={route.kind === "exam"} folders={workspace.folders} configured={workspace.model.configured} />}
        {workspace && route.kind === "scale" && <ScalePage scales={workspace.scales} create={() => setModal({ kind: "scale" })} />}
        {showEmpty && <div className="empty panel">
          <span className="empty-icon"><FolderOpen size={28} /></span>
          <h1>Moja študovňa</h1><p className="muted">Vytvor zložku pre prvý predmet alebo skupinu podkladov.</p>
          <button className="button primary" onClick={() => setModal({ kind: "folder" })}><Plus size={18} />Vytvoriť zložku</button>
        </div>}
        {workspace && (folderId || materialId) && !folder && !detail && !loadError &&
          <StatusNotice>Načítavam {materialId ? "podklad" : "zložku"}.</StatusNotice>}
        {folder && scale && <FolderPage data={folder} scale={scale}
          settings={() => setModal({ kind: "folder", folder: folder.folder })}
          deleteFolder={() => setModal({ kind: "delete-folder", folder: folder.folder })}
          deleteMaterial={confirmMaterialDeletion}
          upload={() => setModal({ kind: "upload", folder: folder.folder })} />}
        {detail && scale && <MaterialPage data={detail} scale={scale} refresh={refresh}
          openQuiz={(topic, subtopic) => openQuiz(detail.material, topic, subtopic)}
          openPdf={canExportPdf ? () => openPdf(detail.material) : undefined}
          deleteMaterial={() => confirmMaterialDeletion(detail.material)}
          openSource={(source) => openSource(detail.material, source)} />}
      </main>
    </div>
    {workspace && modal?.kind === "folder" && <FolderDialog folder={modal.folder} scales={workspace.scales} close={close} saved={savedFolder} />}
    {workspace && modal?.kind === "upload" && <UploadDialog folder={modal.folder} model={workspace.model} close={close} saved={uploaded} />}
    {modal?.kind === "scale" && <ScaleDialog close={close} saved={savedScale} />}
    {modal?.kind === "quiz" && <QuizDialog material={modal.material} topic={modal.topic} subtopic={modal.subtopic}
      close={close} onAnswer={refresh} openPdf={canExportPdf ? () => openPdf(modal.material) : undefined} />}
    {modal?.kind === "results-pdf" && <ResultsPdfDialog material={modal.material} close={close} />}
    {modal?.kind === "source" && <SourceDialog material={modal.material} source={modal.source} close={close} />}
    {modal?.kind === "delete-folder" && <DeleteDialog title="Odstrániť zložku?" name={modal.folder.name}
      description="Odstránia sa aj všetky podklady v zložke vrátane súborov a uložených odpovedí."
      remove={() => removeFolder(modal.folder)} close={close} />}
    {modal?.kind === "delete-material" && <DeleteDialog title="Odstrániť podklad?" name={modal.material.fileName}
      description="Odstráni sa súbor, kvízy aj uložené odpovede z tohto podkladu."
      remove={() => removeMaterial(modal.material)} close={close} />}
  </div>;
}

function FolderPage({ data, scale, upload, settings, deleteFolder, deleteMaterial }: {
  data: FolderOverview; scale: Scale; upload: () => void; settings: () => void;
  deleteFolder: () => void; deleteMaterial: (material: Material) => void;
}) {
  const ready = data.materials.filter((material) => material.state === "READY");
  const total = ready.reduce((sum, item) => sum + item.progress.total, 0);
  const verified = ready.reduce((sum, item) => sum + item.progress.verified, 0);
  return <>
    <div className="page-heading">
      <div className="page-identity"><span className="heading-icon"><FolderOpen size={28} strokeWidth={1.8} /></span>
        <div><h1>{data.folder.name}</h1><p>{plural(data.materials.length, "študijný podklad", "študijné podklady", "študijných podkladov")}</p></div>
      </div>
      <div className="page-actions">
        <button className="button secondary settings-button" onClick={settings} aria-label="Nastavenia zložky" title="Nastavenia zložky"><Settings2 size={18} /></button>
        <button className="button secondary settings-button danger-icon" onClick={deleteFolder}
          aria-label="Odstrániť zložku" title="Odstrániť zložku"><Trash2 size={17} /></button>
        <button className="button primary" onClick={upload}><Upload size={17} />Pridať podklad</button>
      </div>
    </div>
    <div className="folder-stats">
      <div className="stat panel"><span className="stat-icon lavender"><FileText size={20} /></span><div><span>Pripravené podklady</span><strong>{ready.length}</strong></div></div>
      <div className="stat panel"><span className="stat-icon mint"><CircleCheck size={20} /></span><div><span>Overené podtémy</span><strong>{verified}<small> / {total}</small></strong></div></div>
      <button type="button" className="stat stat-button panel" onClick={settings}>
        <span className="stat-icon blue"><SlidersHorizontal size={20} /></span>
        <span className="stat-text"><span>Stupnica</span><strong>{scale.name}</strong></span><ChevronRight size={17} className="stat-arrow" />
      </button>
    </div>
    <section className="material-section" aria-labelledby="materials-title">
      <div className="section-heading"><h2 id="materials-title">Podklady</h2></div>
      {data.materials.length > 0 ? <div className="material-list panel">
        <div className="list-head"><span>Súbor</span><span>Zvládnutie učiva</span></div>
        {data.materials.map((material) => <div className="material-entry" key={material.id}>
          <a className="material-row" href={materialLink(material.id)}>
            <div className="material-identity"><FileIcon type={material.type} />
              <div className="material-info"><strong>{material.fileName}</strong>
                <span>{typeLabels[material.type]} · {formatSize(material.size)}{material.sample ? " · Ukážkový podklad"
                  : material.state === "READY" ? ` · ${plural(material.progress.total, "podtéma", "podtémy", "podtém")}` : ""}</span>
              </div>
            </div>
            <div className="row-progress">
              {material.state === "READY" ? <Score progress={material.progress} scale={scale} size="small" />
                : processing(material) ? <span className="small-status"><LoaderCircle size={15} className="spin" />Spracúva sa</span>
                  : <span className="small-status failed">Spracovanie zlyhalo</span>}
            </div>
            <ChevronRight size={18} className="row-chevron" />
          </a>
          <button type="button" className="icon-button danger-icon material-delete" title="Odstrániť podklad"
            aria-label={`Odstrániť ${material.fileName}`} onClick={() => deleteMaterial(material)}><Trash2 size={17} /></button>
        </div>)}
      </div> : <div className="empty panel">
        <span className="empty-icon"><FilePlus2 size={27} /></span>
        <h3>Pridaj prvý podklad</h3><p className="muted">Nahraj PDF, Word alebo PowerPoint a StudyBuddy z neho pripraví otázky.</p>
        <button className="button secondary" onClick={upload}><Plus size={17} />Vybrať súbor</button>
      </div>}
    </section>
  </>;
}

function MaterialPage({ data, scale, refresh, openQuiz, openSource, openPdf, deleteMaterial }: {
  data: MaterialDetail; scale: Scale; refresh: () => void;
  openQuiz: (topic?: string, subtopic?: string) => void; openSource: (source: SourceLabel) => void; openPdf?: () => void;
  deleteMaterial: () => void;
}) {
  const { material, coverage } = data;
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const leaves = data.topics.flatMap((topic) => topic.subtopics);
  const weakest = [...leaves].sort((a, b) => (a.progress.percent ?? -1) - (b.progress.percent ?? -1))[0];
  const questionCount = leaves.reduce((sum, subtopic) => sum + subtopic.questionCount, 0);
  const coveredPercent = coverage ? 100 * coverage.covered / coverage.total : null;
  const canExpand = material.state === "READY" && !material.sample && coverage !== null
    && 100 * coverage.covered < coverage.target * coverage.total;

  async function retry() {
    setBusy(true);
    setError("");
    try { await api.retry(material.id); refresh(); }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setBusy(false); }
  }

  return <>
    <div className="page-heading material-heading">
      <div className="page-identity"><FileIcon type={material.type} large />
        <div><h1>{material.fileName.replace(/\.[^.]+$/, "")}</h1>
          <p>{typeLabels[material.type]} · {formatSize(material.size)}
            {material.sample ? " · Ukážkový podklad" : questionCount > 0 ? ` · ${plural(questionCount, "otázka", "otázky", "otázok")}` : ""}</p></div>
      </div>
      <div className="page-actions">
        <button className="button secondary settings-button danger-icon" onClick={deleteMaterial}
          aria-label="Odstrániť podklad" title="Odstrániť podklad"><Trash2 size={17} /></button>
        <a className="button secondary" href={api.file(material.id)} target={material.type === "PDF" ? "_blank" : undefined} rel="noreferrer">
          Originál <ArrowUpRight size={16} />
        </a>
        {openPdf && <button className="button secondary" onClick={openPdf}><FileText size={16} />PDF s výsledkami</button>}
        {material.state === "READY" && <button className="button primary" onClick={() => openQuiz()}><Play size={16} />Spustiť kvíz</button>}
      </div>
    </div>
    {processing(material) && <StatusNotice>{coverage
      ? "Dopĺňam otázky k vynechaným častiam podkladu."
      : "Spracúvam podklad a pripravujem témy, otázky a odkazy na zdroje."}</StatusNotice>}
    {error && <StatusNotice error>{error}</StatusNotice>}
    {material.state === "FAILED" && <div className="state-box panel">
      <StatusNotice error>{material.error ?? "Spracovanie zlyhalo."}</StatusNotice>
      <button className="button secondary" onClick={retry} disabled={busy}>
        <RotateCw size={16} className={busy ? "spin" : ""} />Spracovať znova
      </button>
    </div>}
    {coverage && coveredPercent !== null && <section className="coverage-summary panel" aria-label="Pokrytie podkladu">
      <div>
        <h2>{coverage.pageBased ? "Pokrytie strán" : "Pokrytie textu"}</h2>
        <p><strong>{formatPercent(coveredPercent)}</strong> · cieľ {formatPercent(coverage.target)} podľa odkazov otázok</p>
      </div>
      {canExpand && <button className="button secondary" onClick={retry} disabled={busy}>
        <RotateCw size={16} className={busy ? "spin" : ""} />Doplniť otázky
      </button>}
    </section>}
    {material.state === "READY" && <>
      {material.error && <StatusNotice error>{material.error}</StatusNotice>}
      <div className="result-summary">
        <section className="result-card panel">
          <div className="result-header"><span className="stat-icon lavender"><GraduationCap size={22} /></span>
            <div><h2>Zvládnutie celého podkladu</h2><p>{scale.name} stupnica</p></div></div>
          <Score progress={material.progress} scale={scale} size="large" />
          <div className="coverage"><CircleCheck size={15} /><span>Overené {material.progress.verified} z {material.progress.total} podtém</span></div>
        </section>
        {weakest && <section className="practice-card">
          <span className="stat-icon"><ListChecks size={23} /></span>
          <div><h2>{weakest.progress.percent === null ? "Začni prvou podtémou" : "Zameraj sa na podtému"}</h2><p>{weakest.name}</p></div>
          <button className="button secondary" onClick={() => openQuiz(undefined, weakest.id)}>
            Precvičiť podtému <ArrowUpRight size={16} />
          </button>
        </section>}
      </div>
      <section className="topics" aria-labelledby="topics-title">
        <div className="section-heading"><h2 id="topics-title">Témy a podtémy</h2>
          <span className="muted small-text">{plural(leaves.length, "podtéma", "podtémy", "podtém")}</span></div>
        {data.topics.map((topic) => <div className="topic panel" key={topic.id}>
          <div className="topic-heading">
            <div><h3>{topic.name}</h3>
              {topic.progress.percent !== null && <span className="topic-total">{formatPercent(topic.progress.percent)}</span>}</div>
            <button type="button" className="button subtle" onClick={() => openQuiz(topic.id)}><Play size={14} />Kvíz z témy</button>
          </div>
          {topic.subtopics.map((subtopic) => <div className="subtopic" key={subtopic.id}>
            <div className="subtopic-info"><strong>{subtopic.name}</strong>
              <span className="material-reference">{material.fileName}</span>
              <Sources material={material} sources={subtopic.sources} open={openSource} />
            </div>
            <div className="subtopic-score"><Score progress={subtopic.progress} scale={scale} />
              <small>{subtopic.progress.answered} z {subtopic.questionCount} otázok zodpovedaných</small>
            </div>
            <ScoreHistory points={subtopic.history} scale={scale} />
            <button type="button" className="button secondary practice-button" aria-label={`Precvičiť ${subtopic.name}`}
              onClick={() => openQuiz(undefined, subtopic.id)}>Precvičiť <ChevronRight size={15} /></button>
          </div>)}
        </div>)}
      </section>
      <p className="score-hint"><CircleHelp size={16} />
        Podtéma je overená po zodpovedaní troch rôznych otázok. Celkové skóre je priemer overených podtém.</p>
    </>}
  </>;
}

function ScalePage({ scales, create }: { scales: Scale[]; create: () => void }) {
  return <>
    <div className="page-heading">
      <div className="page-identity"><span className="heading-icon"><SlidersHorizontal size={28} strokeWidth={1.8} /></span>
        <div><h1>Stupnice hodnotenia</h1><p>Farby a označenia výsledkov si vyberáš v nastaveniach zložky.</p></div>
      </div>
      <button className="button primary" onClick={create}><Plus size={18} />Pridať stupnicu</button>
    </div>
    <div className="scale-grid">
      {scales.map((scale) => <section className="panel scale-card" key={scale.id}>
        <div className="scale-heading"><h2>{scale.name}</h2><span>{scale.builtIn ? "Predvolená" : "Vlastná"}</span></div>
        <div className="scale-preview" aria-hidden="true">
          {scale.bands.map((band, index) => <span key={band.min}
            style={{ backgroundColor: band.color, flex: (scale.bands[index + 1]?.min ?? 101) - band.min }} />)}
        </div>
        <ul className="scale-bands">
          {scale.bands.map((band, index) => <li key={band.min}>
            <span className="band-color" style={{ backgroundColor: band.color }} />
            <span>{bandRange(band, scale.bands[index + 1])}</span>
            {band.label && <strong>{band.label}</strong>}
          </li>)}
        </ul>
      </section>)}
    </div>
  </>;
}
