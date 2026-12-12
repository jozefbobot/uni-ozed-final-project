export type MaterialType = "PDF" | "WORD" | "PRESENTATION";
export type MaterialState = "QUEUED" | "PROCESSING" | "READY" | "FAILED";
export const DEFAULT_COVERAGE_TARGET = 75;

export interface ModelStatus {
  provider: "openai" | "ollama";
  model: string;
  configured: boolean;
  pdfImages: boolean;
}

export interface Band {
  min: number;
  color: string;
  label: string;
}

export interface Scale {
  id: string;
  name: string;
  bands: Band[];
  builtIn: boolean;
}

export interface Folder {
  id: string;
  name: string;
  scaleId: string;
  coverageTarget: number;
}

export interface Workspace {
  folders: Folder[];
  scales: Scale[];
  model: ModelStatus;
}

export interface Progress {
  percent: number | null;
  answered: number;
  verified: number;
  total: number;
}

export interface ScorePoint {
  createdAt: number;
  percent: number;
}

export interface Material {
  id: string;
  folderId: string;
  fileName: string;
  type: MaterialType;
  state: MaterialState;
  size: number;
  createdAt: number;
  sample: boolean;
  error: string | null;
  progress: Progress;
}

export type MaterialReference = Pick<Material, "id" | "fileName" | "type">;

export interface SourceLabel {
  id: string;
  position: number;
  label: string;
}

export interface Source extends SourceLabel {
  text: string;
}

export interface Subtopic {
  id: string;
  name: string;
  questionCount: number;
  progress: Progress;
  sources: SourceLabel[];
  history: ScorePoint[];
}

export interface Topic {
  id: string;
  name: string;
  progress: Progress;
  subtopics: Subtopic[];
}

export interface MaterialDetail {
  material: Material;
  folder: Folder;
  topics: Topic[];
  coverage: { covered: number; total: number; target: number; pageBased: boolean } | null;
}

export interface FolderOverview {
  folder: Folder;
  materials: Material[];
}

export interface QuizQuestion {
  id: string;
  topic: string;
  subtopic: string;
  kind: "CHOICE" | "OPEN";
  prompt: string;
  options: string[];
}

export interface Quiz {
  title: string;
  questions: QuizQuestion[];
}

export interface ExamMaterial {
  id: string;
  folderId: string;
  fileName: string;
  type: MaterialType;
  questionCount: number;
}

export interface ExamQuestion {
  materialId: string;
  fileName: string;
  materialType: MaterialType;
  question: QuizQuestion;
}

export interface ExamRun {
  id: string;
  deadline: number | null;
  questions: ExamQuestion[];
}

export interface ExamMark {
  position: number;
  halfPoints: number;
  feedback: string;
}

export interface ExamSummary {
  id: string;
  startedAt: number;
  deadline: number | null;
  submittedAt: number;
  materialNames: string[];
  questionCount: number;
  answeredCount: number;
  gradedCount: number;
  halfPoints: number;
}

export interface ExamDetail {
  summary: ExamSummary;
  questions: {
    question: ExamQuestion;
    answer: string;
    mark: ExamMark | null;
    modelAnswer: string;
    explanation: string;
    sources: Source[];
  }[];
}

export interface AnswerResult {
  halfPoints: number;
  feedback: string;
  modelAnswer: string;
  explanation: string;
  sources: SourceLabel[];
  subtopicProgress: Progress;
  materialProgress: Progress;
}

async function fetchResponse(path: string, init?: RequestInit): Promise<Response> {
  const response = await fetch(`/api${path}`, init).catch(() => {
    throw new Error("Nepodarilo sa pripojiť k StudyBuddy. Skontroluj, či je aplikácia spustená.");
  });
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    throw new Error(body?.detail || body?.message || `Požiadavka zlyhala (${response.status}).`);
  }
  return response;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  return (await fetchResponse(path, init)).json();
}

function json(method: string, body: object): RequestInit {
  return { method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) };
}

const folderPath = (id: string) => `/folders/${encodeURIComponent(id)}`;
const materialPath = (id: string) => `/materials/${encodeURIComponent(id)}`;
const examPath = (id: string) => `/exams/${encodeURIComponent(id)}`;

export const api = {
  workspace: () => request<Workspace>("/workspace"),
  folder: (id: string) => request<FolderOverview>(folderPath(id)),
  material: (id: string) => request<MaterialDetail>(materialPath(id)),
  saveFolder: (name: string, scaleId: string, coverageTarget: number, id?: string) =>
    request<Folder>(id ? folderPath(id) : "/folders", json(id ? "PUT" : "POST", { name, scaleId, coverageTarget })),
  deleteFolder: async (id: string) => { await fetchResponse(folderPath(id), { method: "DELETE" }); },
  deleteMaterial: async (id: string) => { await fetchResponse(materialPath(id), { method: "DELETE" }); },
  createScale: (name: string, bands: Band[]) => request<Scale>("/scales", json("POST", { name, bands })),
  upload: (id: string, file: File, useImages: boolean, coverageTarget: number) => {
    const body = new FormData();
    body.append("file", file);
    body.append("useImages", String(useImages));
    body.append("coverageTarget", String(coverageTarget));
    return request<Material>(`${folderPath(id)}/materials`, { method: "POST", body });
  },
  retry: (id: string) => request<Material>(`${materialPath(id)}/retry`, { method: "POST" }),
  quiz: (id: string, topic?: string, subtopic?: string) => {
    const query = new URLSearchParams();
    if (topic) query.set("topic", topic);
    if (subtopic) query.set("subtopic", subtopic);
    return request<Quiz>(`${materialPath(id)}/quiz?${query}`);
  },
  examMaterials: () => request<ExamMaterial[]>("/exams/materials"),
  startExam: (materialIds: string[], questionCount: number, minutes: number | null) =>
    request<ExamRun>("/exams", json("POST", { materialIds, questionCount, minutes })),
  examHistory: () => request<ExamSummary[]>("/exams/history"),
  exam: (id: string) => request<ExamDetail>(examPath(id)),
  submitExam: (id: string, answers: string[]) =>
    request<ExamDetail>(`${examPath(id)}/submission`, json("PUT", { answers })),
  gradeExamQuestion: (id: string, position: number) =>
    request<ExamMark>(`${examPath(id)}/questions/${position}/grade`, { method: "POST" }),
  deleteExam: async (id: string) => { await fetchResponse(examPath(id), { method: "DELETE" }); },
  answer: (id: string, questionId: string, attemptId: string, answer: string) =>
    request<AnswerResult>(`${materialPath(id)}/answers`, json("POST", { questionId, attemptId, answer })),
  resultsPdf: async (id: string, layout: File | null, signal: AbortSignal) => {
    const body = new FormData();
    if (layout) body.append("layout", layout);
    const response = await fetchResponse(`${materialPath(id)}/results-pdf`, { method: "POST", body, signal });
    return {
      pdf: await response.blob(),
      unmatched: Number(response.headers.get("X-StudyBuddy-Unmatched-Sources") ?? "0"),
    };
  },
  source: (id: string, sourceId: string) =>
    request<Source>(`${materialPath(id)}/sources/${encodeURIComponent(sourceId)}`),
  file: (id: string, page?: number) => `/api${materialPath(id)}/file${page ? `#page=${page}` : ""}`,
};

export function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : "Požiadavka zlyhala. Skús znova.";
}
