// The managed settings parser from the retired web UI; the native Kotlin parser must accept the same files
// (scripts/native-managed-config.test.mjs runs both on one fixture set).
import { parseSeasons, validQuizzes, RECOMMEND_AFTER_CHOICES, tabletColors, tabletIcons, normalizeWeatherPlace, parseYouTubeSource,
  type Season, type QuizSet } from "./schemaHelpers";

type AdminSettings = { inactivityTimeoutMinutes: number; allowSameChannelRecommendations: boolean; recommendAfter: number;
  autoplayNext: boolean; manageNotifications: boolean; libraryEnabled: boolean; volumeLimitPercent?: number; [key: string]: unknown };
type TabletPreferences = Record<string, unknown>;
type TimeLimits = Record<string, unknown>;

export interface ManagedLink { title: string; url: string }
/** Notification tone ids; the same set as NotificationSounds.TONES in the native code. */
export const notificationSoundIds = ["chime", "ripple", "bell", "tap", "drop", "pop"] as const;
export interface ManagedCatalog { title: string; url: string }
export type KioskSettings = Pick<AdminSettings, "inactivityTimeoutMinutes" | "allowSameChannelRecommendations" |
  "recommendAfter" | "autoplayNext" | "libraryEnabled">;
export interface ManagedSettings {
  version: 1 | 2;
  seasons?: Season[];
  tablet?: Partial<TabletPreferences>;
  links?: ManagedLink[];
  youtubeChannels?: string[];
  timeLimits?: Partial<TimeLimits>;
  quizzes?: QuizSet[];
  // v2 only. lockScreen and weather are merged into `tablet`; downtime into `timeLimits`.
  profile?: string;
  revision?: number;
  apps?: { allowed?: string[]; hidden?: string[] };
  /** Same shape as SystemBridge.setVolumeLimit; "off" gives { enabled: false }. */
  volumeLimit?: { enabled: boolean; percent?: number };
  catalogs?: ManagedCatalog[];
  notificationSound?: typeof notificationSoundIds[number];
  adminPinHash?: string;
  kiosk?: Partial<KioskSettings>;
}
const timeOfDay = /^([01]\d|2[0-3]):[0-5]\d$/;
const packageName = /^[A-Za-z][\w]*(\.[A-Za-z][\w]*)+$/;
const pinHash = /^pbkdf2-sha256:(?:[\da-f]{2}){8,64}:[\da-f]{64}$/;
export function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
export function text(value: unknown, max: number): value is string {
  return typeof value === "string" && value.trim().length > 0 && value.length <= max;
}
function httpsUrl(value: unknown): value is string {
  if (typeof value !== "string") return false;
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !!url.hostname && !url.username && !url.password;
  } catch { return false; }
}
/** A link typed by an admin: a bare site name gets https, anything else that is not https is refused. */
export function parseLinkInput(title: string, input: string): ManagedLink | null {
  const typed = input.trim();
  const candidate = /^[a-z][a-z\d+.-]*:\/\//i.test(typed) ? typed : `https://${typed}`;
  if (!typed || /\s/.test(typed) || !httpsUrl(candidate)) return null;
  const url = new URL(candidate);
  if (!url.hostname.includes(".")) return null;
  return { title: (title.trim() || url.hostname.replace(/^www\./, "")).slice(0, 120), url: url.href };
}
function downtimeWindow(result: ManagedSettings, downtime: Record<string, unknown>): boolean {
  if (typeof downtime.from !== "string" || typeof downtime.until !== "string"
    || !timeOfDay.test(downtime.from) || !timeOfDay.test(downtime.until)) return false;
  result.timeLimits = { ...result.timeLimits, downtimeEnabled: true, start: downtime.from, end: downtime.until };
  return true;
}
function packageList(value: unknown): string[] | null {
  if (!Array.isArray(value) || value.length > 500 || !value.every(item => typeof item === "string" && packageName.test(item))) return null;
  return [...new Set(value as string[])];
}
/**
 * v2 keys. Unlike v1 timeLimits/tablet (also whole-file rejection), nothing here is dropped quietly:
 * any invalid v2 value rejects the whole file. Returns false to reject.
 */
function parseV2(value: Record<string, unknown>, result: ManagedSettings): boolean {
  if (value.profile !== undefined) {
    if (typeof value.profile !== "string" || !value.profile.trim() || value.profile.trim().length > 64) return false;
    result.profile = value.profile.trim();
  }
  if (value.revision !== undefined) {
    if (typeof value.revision !== "number" || !Number.isSafeInteger(value.revision) || value.revision < 0) return false;
    result.revision = value.revision;
  }
  if (value.apps !== undefined) {
    if (!object(value.apps)) return false;
    result.apps = {};
    for (const key of ["allowed", "hidden"] as const) {
      if (value.apps[key] === undefined) continue;
      const list = packageList(value.apps[key]);
      if (!list) return false;
      result.apps[key] = list;
    }
  }
  if (value.downtime !== undefined && (!object(value.downtime) || !downtimeWindow(result, value.downtime))) return false;
  if (value.volumeCap !== undefined) {
    const cap = value.volumeCap;
    if (cap === "off") result.volumeLimit = { enabled: false };
    else if (typeof cap === "number" && Number.isInteger(cap) && cap >= 1 && cap <= 100) result.volumeLimit = { enabled: true, percent: cap };
    else return false;
  }
  if (value.lockScreen !== undefined) {
    if (!object(value.lockScreen)) return false;
    const lock = value.lockScreen;
    const tablet: Partial<TabletPreferences> = { ...result.tablet };
    if (lock.enabled !== undefined) {
      if (typeof lock.enabled !== "boolean") return false;
      tablet.lockScreenEnabled = lock.enabled;
    }
    if (lock.clockStyle !== undefined) {
      if (lock.clockStyle !== "digital" && lock.clockStyle !== "date" && lock.clockStyle !== "analog") return false;
      tablet.clockStyle = lock.clockStyle;
    }
    if (lock.background !== undefined) {
      if (lock.background !== "wallpaper" && lock.background !== "black") return false;
      tablet.lockBackground = lock.background;
    }
    result.tablet = tablet;
  }
  if (value.weather !== undefined) {
    if (!object(value.weather)) return false;
    const weather = value.weather;
    const tablet: Partial<TabletPreferences> = { ...result.tablet };
    if (weather.enabled !== undefined) {
      if (typeof weather.enabled !== "boolean") return false;
      tablet.weatherEnabled = weather.enabled;
    }
    if (weather.unit !== undefined) {
      if (weather.unit !== "celsius" && weather.unit !== "fahrenheit") return false;
      tablet.weatherUnit = weather.unit;
    }
    if (weather.place !== undefined) {
      const place = normalizeWeatherPlace(weather.place);
      if (!place) return false;
      tablet.weatherPlace = place;
    }
    if (tablet.weatherEnabled && !tablet.weatherPlace) return false;
    result.tablet = tablet;
  }
  if (value.catalogs !== undefined) {
    if (!Array.isArray(value.catalogs) || value.catalogs.length > 50) return false;
    const catalogs: ManagedCatalog[] = [];
    for (const catalog of value.catalogs) {
      if (!object(catalog) || !httpsUrl(catalog.url) || (catalog.name !== undefined && typeof catalog.name !== "string")) return false;
      const url = new URL(catalog.url);
      catalogs.push({ title: (typeof catalog.name === "string" && catalog.name.trim() || url.hostname).slice(0, 120), url: url.href });
    }
    result.catalogs = catalogs.filter((catalog, index) => catalogs.findIndex(other => other.url === catalog.url) === index);
  }
  if (value.notificationSound !== undefined) {
    if (!notificationSoundIds.includes(value.notificationSound as typeof notificationSoundIds[number])) return false;
    result.notificationSound = value.notificationSound as typeof notificationSoundIds[number];
  }
  if (value.kiosk !== undefined) {
    if (!object(value.kiosk)) return false;
    const kiosk = value.kiosk;
    result.kiosk = {};
    if (kiosk.screenSaverMinutes !== undefined) {
      const minutes = kiosk.screenSaverMinutes;
      if (typeof minutes !== "number" || !Number.isInteger(minutes) || minutes < 1 || minutes > 60) return false;
      result.kiosk.inactivityTimeoutMinutes = minutes;
    }
    if (kiosk.youtubeRecommendAfter !== undefined) {
      const after = RECOMMEND_AFTER_CHOICES.find(choice => choice === kiosk.youtubeRecommendAfter);
      if (after === undefined) return false;
      result.kiosk.recommendAfter = after;
    }
    for (const [key, localKey] of [["youtubeSameChannelRecommendations", "allowSameChannelRecommendations"],
      ["youtubeAutoplay", "autoplayNext"], ["library", "libraryEnabled"]] as const) {
      if (kiosk[key] === undefined) continue;
      if (typeof kiosk[key] !== "boolean") return false;
      result.kiosk[localKey] = kiosk[key];
    }
  }
  if (value.admin !== undefined) {
    if (!object(value.admin) || typeof value.admin.pinHash !== "string" || !pinHash.test(value.admin.pinHash)) return false;
    result.adminPinHash = value.admin.pinHash;
  }
  return true;
}
export function parseManagedSettings(raw: string): ManagedSettings | null {
  try {
    const value: unknown = JSON.parse(raw);
    if (!object(value) || (value.version !== 1 && value.version !== 2)) return null;
    const result: ManagedSettings = { version: value.version };
    if (value.seasons !== undefined) {
      const seasons = parseSeasons(value.seasons);
      if (!seasons) return null;
      result.seasons = seasons;
    }
    if (value.tablet !== undefined) {
      if (!object(value.tablet)) return null;
      const tablet = value.tablet;
      result.tablet = {};
      if (tablet.name !== undefined) {
        if (typeof tablet.name !== "string" || tablet.name.trim().length > 24) return null;
        result.tablet.tabletName = tablet.name.trim();
      }
      if (tablet.icon !== undefined) {
        if (!tabletIcons.includes(tablet.icon as typeof tabletIcons[number])) return null;
        result.tablet.tabletIcon = tablet.icon as typeof tabletIcons[number];
      }
      if (tablet.color !== undefined) {
        if (!tabletColors.includes(tablet.color as typeof tabletColors[number])) return null;
        result.tablet.tabletColor = tablet.color as typeof tabletColors[number];
      }
    }
    if (value.links !== undefined) {
      if (!Array.isArray(value.links) || value.links.length > 100) return null;
      const links: ManagedLink[] = [];
      for (const link of value.links) {
        if (!object(link) || !text(link.title, Infinity) || !httpsUrl(link.url)) return null;
        links.push({ title: link.title.trim().slice(0, 120), url: new URL(link.url).href });
      }
      result.links = links.filter((link, index) => links.findIndex(other => other.url === link.url) === index);
    }
    if (value.youtubeChannels !== undefined) {
      if (!Array.isArray(value.youtubeChannels) || value.youtubeChannels.length > 100) return null;
      for (const channel of value.youtubeChannels) {
        if (typeof channel !== "string") return null;
        if (!/^UC[\w-]{22}$/.test(channel) && parseYouTubeSource(channel)?.kind !== "channel") return null;
      }
      result.youtubeChannels = [...new Set(value.youtubeChannels)];
    }
    if (value.timeLimits !== undefined) {
      if (!object(value.timeLimits)) return null;
      const limits = value.timeLimits;
      result.timeLimits = {};
      if (limits.quizBreakMinutes !== undefined) {
        if (![0, 20, 30, 45, 60].includes(limits.quizBreakMinutes as number)) return null;
        result.timeLimits.quizBreakMinutes = limits.quizBreakMinutes as number;
      }
      for (const key of ["weekdayMinutes", "weekendMinutes", "earnedCapMinutes"] as const) {
        if (limits[key] === undefined) continue;
        if (typeof limits[key] !== "number" || !Number.isInteger(limits[key]) || limits[key] < 0 || limits[key] > 1440) return null;
        result.timeLimits[key] = limits[key];
      }
      if (limits.downtime !== undefined) {
        const downtime = limits.downtime;
        if (!object(downtime) || !downtimeWindow(result, downtime)) return null;
      }
    }
    if (value.quizzes !== undefined) {
      if (!validQuizzes(value.quizzes)) return null;
      result.quizzes = value.quizzes;
    }
    if (value.version === 2 && !parseV2(value, result)) return null;
    return result;
  } catch { return null; }
}
export function managedTabletPreferences(local: TabletPreferences, managed?: Partial<TabletPreferences>): TabletPreferences {
  return { ...local, ...managed };
}
export function preserveLocalManagedValues<T extends object>(local: T, next: T, managed?: Partial<T>): T {
  const result = { ...next };
  for (const key of Object.keys(managed ?? {}) as (keyof T)[]) result[key] = local[key];
  return result;
}
