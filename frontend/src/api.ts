export type MaterialType = "PDF" | "WORD" | "PRESENTATION";
export type MaterialState = "QUEUED" | "PROCESSING" | "READY" | "FAILED";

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

export interface AnswerResult {
  halfPoints: number;
  feedback: string;
  modelAnswer: string;
  explanation: string;
  sources: SourceLabel[];
  subtopicProgress: Progress;
  materialProgress: Progress;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api${path}`, init).catch(() => {
    throw new Error("Nepodarilo sa pripojiť k StudyBuddy. Skontroluj, či je aplikácia spustená.");
  });
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    throw new Error(body?.detail || body?.message || `Požiadavka zlyhala (${response.status}).`);
  }
  return response.json();
}

function json(method: string, body: object): RequestInit {
  return { method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) };
}

const folderPath = (id: string) => `/folders/${encodeURIComponent(id)}`;
const materialPath = (id: string) => `/materials/${encodeURIComponent(id)}`;

export const api = {
  workspace: () => request<Workspace>("/workspace"),
  folder: (id: string) => request<FolderOverview>(folderPath(id)),
  material: (id: string) => request<MaterialDetail>(materialPath(id)),
  saveFolder: (name: string, scaleId: string, id?: string) =>
    request<Folder>(id ? folderPath(id) : "/folders", json(id ? "PUT" : "POST", { name, scaleId })),
  createScale: (name: string, bands: Band[]) => request<Scale>("/scales", json("POST", { name, bands })),
  upload: (id: string, file: File, useImages: boolean) => {
    const body = new FormData();
    body.append("file", file);
    body.append("useImages", String(useImages));
    return request<Material>(`${folderPath(id)}/materials`, { method: "POST", body });
  },
  retry: (id: string) => request<Material>(`${materialPath(id)}/retry`, { method: "POST" }),
  quiz: (id: string, topic?: string, subtopic?: string) => {
    const query = new URLSearchParams();
    if (topic) query.set("topic", topic);
    if (subtopic) query.set("subtopic", subtopic);
    return request<Quiz>(`${materialPath(id)}/quiz?${query}`);
  },
  answer: (id: string, questionId: string, attemptId: string, answer: string) =>
    request<AnswerResult>(`${materialPath(id)}/answers`, json("POST", { questionId, attemptId, answer })),
  source: (id: string, sourceId: string) =>
    request<Source>(`${materialPath(id)}/sources/${encodeURIComponent(sourceId)}`),
  file: (id: string, page?: number) => `/api${materialPath(id)}/file${page ? `#page=${page}` : ""}`,
};

export function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : "Požiadavka zlyhala. Skús znova.";
}
