import { afterEach, describe, expect, it, vi } from "vitest";
import example from "../docs/openpanel-config.example.json";
import schema from "../docs/openpanel-config.schema.json";
import { parseManagedSettings } from "./managedSettings";
import { deriveHash } from "./pinHash";
import { createPinHash, deliverySteps, importConfig, outputs, validateConfig } from "./config";

afterEach(() => vi.unstubAllGlobals());
describe("offline config builder", () => {
  it("round-trips the example through schema validation and the app parser", () => {
    const config = importConfig(JSON.stringify(example));
    expect(validateConfig(config)).toEqual([]);
    expect(parseManagedSettings(outputs(config).file)).toEqual(parseManagedSettings(JSON.stringify(example)));
    expect(Object.keys(config).sort()).toEqual(Object.keys(schema.properties).sort());
  });
  it("imports partial kiosk settings and rejects invalid kiosk imports", () => {
    const config = { version: 2, kiosk: { screenSaverMinutes: 8, youtubeSameChannelRecommendations: false,
      youtubeRecommendAfter: 0, youtubeAutoplay: false, library: true } };
    expect(importConfig(outputs(config).file)).toEqual(config);
    expect(importConfig('{"version":2,"kiosk":{"library":false}}').kiosk).toEqual({ library: false });
    for (const kiosk of [{ screenSaverMinutes: 61 }, { youtubeRecommendAfter: 4 }, { youtubeAutoplay: "false" }]) {
      expect(() => importConfig(JSON.stringify({ version: 2, kiosk }))).toThrow();
    }
  });
  it("keeps every imported key, nested extensions, empty values and both downtime locations", () => {
    const config = { ...example, future: { flag: false }, tablet: { ...example.tablet, future: 1 }, links: [],
      timeLimits: { downtime: { from: "19:00", until: "06:00" } } };
    expect(JSON.parse(outputs(importConfig(JSON.stringify(config))).file)).toEqual(config);
  });
  it("exports a named file and a single-line MDM value with identical content", () => {
    const result = outputs(example);
    expect(result.filename).toBe("openpanel-managed.json");
    expect(result.key).toBe("openpanel_config");
    expect(result.mdm).not.toMatch(/[\r\n]/);
    expect(JSON.parse(result.file)).toEqual(example);
    expect(JSON.parse(result.mdm)).toEqual(example);
  });
  it.each(["arborxr", "headwind", "generic"] as const)("provides %s delivery steps", mdm => {
    expect(deliverySteps(mdm).join(" ")).toContain(mdm === "generic" ? "openpanel_config_url" : "Android/media/com.orgista.openpanel/openpanel-managed.json");
  });
  it("documents both managed configuration keys", () => {
    const steps = deliverySteps("generic").join(" ");
    expect(steps).toContain("openpanel_config");
    expect(steps).toContain("one-line JSON");
    expect(steps).toContain("https");
    expect(steps).not.toContain("later");
  });
  it("rejects invalid output, malformed imports and plaintext PIN imports", () => {
    for (const config of [{ version: 2, revision: -1 }, { version: 1 }, { ...example, admin: { pin: "1234" } },
      { version: 2, weather: { enabled: true } }, { version: 2, apps: { allowed: ["a.b", "a.b"] } },
      { version: 2, youtubeChannels: ["invalid"] }]) {
      expect(validateConfig(config).length).toBeGreaterThan(0);
      expect(() => outputs(config)).toThrow();
    }
    expect(() => importConfig("{")).toThrow();
  });
  it("hashes with a random 16-byte salt that the same PBKDF2 derivation verifies", async () => {
    const hash = await createPinHash("4829");
    expect(hash).toMatch(/^pbkdf2-sha256:[a-f0-9]{32}:[a-f0-9]{64}$/);
    expect(await createPinHash("4829")).not.toBe(hash);
    const [, salt, pinHash] = hash.split(":");
    expect(await deriveHash("4829", salt)).toBe(pinHash);
    expect(await deriveHash("0000", salt)).not.toBe(pinHash);
    expect(validateConfig({ version: 2, admin: { pinHash: hash } })).toEqual([]);
  });
});

describe("seasonal config", () => {
  it("round trips seasons and rejects invalid wallpaper lists", () => {
    const season = { name: "Winter", from: "12-01", wallpapers: ["icekingdom", "file:winter-1.jpg"] };
    const config = { version: 2, seasons: [season] };
    expect(importConfig(JSON.stringify(config))).toEqual(config);
    for (const wallpapers of [[], Array(6).fill("mist"), ["file:../x.jpg"], ["file:a/b.png"]]) {
      expect(() => importConfig(JSON.stringify({ ...config, seasons: [{ ...season, wallpapers }] }))).toThrow();
    }
  });
});
