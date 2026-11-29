// Pure helpers the managed settings parser needs, copied from the retired web UI (openpanel-ui src/app/native)
// so the config builder validates exactly what the app used to accept. No storage, bridge or UI code.

export const DEFAULT_INACTIVITY_TIMEOUT_MINUTES = 8;
export const RECOMMEND_AFTER_CHOICES = [0, 3, 5, 10] as const;
export const DEFAULT_RECOMMEND_AFTER = 5;
export const tabletIcons = ["cat", "dog", "rabbit", "bird", "fish", "rocket", "star", "sun", "moon", "flower", "tree", "car", "bike", "music", "gamepad", "palette"] as const;
export const tabletColors = ["#597a96", "#60877d", "#8a7396", "#ac7884", "#a17c59", "#8c8855", "#62718e", "#76777d"] as const;

export interface Season { name: string; from: string; wallpapers: string[] }
export const managedWallpaperName = /^[\w.-]+\.(jpe?g|png|webp)$/;

function validSeasonDate(value: unknown): value is string {
  if (typeof value !== "string" || !/^\d{2}-\d{2}$/.test(value)) return false;
  const [month, day] = value.split("-").map(Number);
  // Leap day is a valid recurring start; in other years it takes effect on March 1.
  const date = new Date(2000, month - 1, day);
  return date.getMonth() === month - 1 && date.getDate() === day;
}

export function parseSeasons(value: unknown): Season[] | null {
  if (!Array.isArray(value)) return null;
  const seasons: Season[] = [];
  for (const season of value) {
    if (!season || typeof season !== "object" || typeof season.name !== "string" || !season.name.trim()
      || !validSeasonDate(season.from) || seasons.some(other => other.from === season.from)
      || !Array.isArray(season.wallpapers) || season.wallpapers.length < 1 || season.wallpapers.length > 5
      || !season.wallpapers.every((id: unknown) => typeof id === "string"
        && (id.startsWith("file:") ? managedWallpaperName.test(id.slice(5)) : /^[\w-]+$/.test(id)))) return null;
    seasons.push({ name: season.name.trim(), from: season.from, wallpapers: [...season.wallpapers] });
  }
  return seasons;
}

export function currentSeason(seasons: Season[], date: Date): Season | undefined {
  const today = `${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
  const sorted = [...seasons].sort((a, b) => a.from.localeCompare(b.from));
  const started = sorted.filter(season => season.from <= today);
  return started[started.length - 1] ?? sorted[sorted.length - 1];
}

function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
function text(value: unknown, max: number): value is string {
  return typeof value === "string" && value.trim().length > 0 && value.length <= max;
}

export interface QuizQuestion { q: string; answers: string[]; correct: number }
export interface QuizSet { name: string; reward: number; questions: QuizQuestion[] }
export const MAX_QUIZ_SETS = 20;
export const MAX_QUIZ_QUESTIONS = 50;
export function validQuizSet(value: unknown): value is QuizSet {
  if (!object(value) || Object.keys(value).some(key => !["name", "reward", "questions"].includes(key))
    || !text(value.name, 80) || !Number.isInteger(value.reward) || (value.reward as number) < 1 || (value.reward as number) > 60
    || !Array.isArray(value.questions) || !value.questions.length || value.questions.length > MAX_QUIZ_QUESTIONS) return false;
  return value.questions.every(question => object(question)
    && !Object.keys(question).some(key => !["q", "answers", "correct"].includes(key)) && text(question.q, 500)
    && Array.isArray(question.answers) && question.answers.length >= 2 && question.answers.length <= 4
    && question.answers.every(answer => text(answer, 200)) && Number.isInteger(question.correct)
    && (question.correct as number) >= 0 && (question.correct as number) < question.answers.length);
}

export function validQuizzes(value: unknown): value is QuizSet[] {
  return Array.isArray(value) && value.length <= MAX_QUIZ_SETS && value.every(validQuizSet);
}

export interface WeatherPlace { name: string; region: string; country: string; latitude: number; longitude: number }
const finite = (value: unknown): value is number => typeof value === "number" && Number.isFinite(value);
const weatherText = (value: unknown) => typeof value === "string" ? value.trim().slice(0, 80) : "";

export function normalizeWeatherPlace(value: unknown): WeatherPlace | null {
  if (!value || typeof value !== "object") return null;
  const place = value as Record<string, unknown>;
  const name = weatherText(place.name);
  if (!name || !finite(place.latitude) || !finite(place.longitude) || Math.abs(place.latitude) > 90 || Math.abs(place.longitude) > 180) return null;
  return { name, region: weatherText(place.region), country: weatherText(place.country), latitude: place.latitude, longitude: place.longitude };
}

export type YouTubeSourceKind = "video" | "channel" | "playlist";
export type YouTubeListType = "playlist" | "user_uploads";

export interface YouTubeSource {
  kind: YouTubeSourceKind;
  sourceId: string;
  sourceLabel: string;
  listType?: YouTubeListType;
}

function cleanVideoId(value: string | null | undefined): string {
  if (!value) return "";
  const id = value.split(/[?&/#]/)[0].trim();
  return /^[A-Za-z0-9_-]{11}$/.test(id) ? id : "";
}

function cleanPlaylistId(value: string | null | undefined): string {
  if (!value) return "";
  const id = value.trim();
  return /^[A-Za-z0-9_-]{10,80}$/.test(id) ? id : "";
}

function cleanChannelId(value: string | null | undefined): string {
  if (!value) return "";
  const id = value.trim();
  return /^UC[A-Za-z0-9_-]{22}$/.test(id) ? id : "";
}

function cleanChannelHandle(value: string | null | undefined): string {
  if (!value) return "";
  try {
    const handle = decodeURIComponent(value).trim();
    return /^@[^\s/?#]{3,30}$/u.test(handle) ? handle : "";
  } catch {
    return "";
  }
}

function cleanUsername(value: string | null | undefined): string {
  if (!value) return "";
  try {
    const username = decodeURIComponent(value).trim();
    return /^[A-Za-z0-9._-]{1,100}$/.test(username) ? username : "";
  } catch {
    return "";
  }
}

function youtubeUrl(input: string): URL | null {
  try {
    const url = new URL(input);
    if (url.protocol !== "https:" && url.protocol !== "http:") return null;
    return url;
  } catch {
    return null;
  }
}

export function parseYouTubeId(input: string): string {
  const trimmed = (input ?? "").trim();
  if (!trimmed) return "";

  const url = youtubeUrl(trimmed);
  if (!url) return cleanVideoId(trimmed);

  const host = url.hostname.toLowerCase();
  if (host === "youtu.be") return cleanVideoId(url.pathname.slice(1));
  if (host === "youtube.com" || host.endsWith(".youtube.com")) {
    const videoId = url.searchParams.get("v");
    if (videoId) return cleanVideoId(videoId);
    const parts = url.pathname.split("/").filter(Boolean);
    const index = parts.findIndex((part) =>
      part === "embed" || part === "shorts" || part === "live"
    );
    if (index >= 0 && parts[index + 1]) return cleanVideoId(parts[index + 1]);
  }
  return "";
}

export function parseYouTubeSource(input: string): YouTubeSource | null {
  const trimmed = (input ?? "").trim();
  if (!trimmed) return null;

  const url = youtubeUrl(trimmed);
  if (!url) {
    const videoId = cleanVideoId(trimmed);
    return videoId
      ? { kind: "video", sourceId: videoId, sourceLabel: videoId }
      : null;
  }

  const host = url.hostname.toLowerCase();
  if (host === "youtu.be") {
    const videoId = cleanVideoId(url.pathname.slice(1));
    return videoId
      ? { kind: "video", sourceId: videoId, sourceLabel: videoId }
      : null;
  }
  if (host !== "youtube.com" && !host.endsWith(".youtube.com")) return null;

  const parts = url.pathname.split("/").filter(Boolean);

  if (parts[0] === "playlist") {
    const playlistId = cleanPlaylistId(url.searchParams.get("list"));
    return playlistId
      ? {
          kind: "playlist",
          sourceId: playlistId,
          sourceLabel: playlistId,
          listType: "playlist",
        }
      : null;
  }

  if (parts[0] === "channel") {
    const channelId = cleanChannelId(parts[1]);
    return channelId
      ? {
          kind: "channel",
          sourceId: `UU${channelId.slice(2)}`,
          sourceLabel: channelId,
          listType: "playlist",
        }
      : null;
  }

  const handle = cleanChannelHandle(parts[0]);
  if (handle) {
    return {
      kind: "channel",
      // The iframe player expects the legacy username-shaped list value and
      // rejects the URL's leading @ character.
      sourceId: handle.slice(1),
      sourceLabel: handle,
      listType: "user_uploads",
    };
  }

  if (parts[0] === "user") {
    const username = cleanUsername(parts[1]);
    return username
      ? {
          kind: "channel",
          sourceId: username,
          sourceLabel: username,
          listType: "user_uploads",
        }
      : null;
  }

  const videoId = parseYouTubeId(trimmed);
  return videoId
    ? { kind: "video", sourceId: videoId, sourceLabel: videoId }
    : null;
}
