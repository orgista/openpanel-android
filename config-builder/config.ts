import schemaJson from "../docs/openpanel-config.schema.json";
import { deriveHash, randomSaltHex } from "./pinHash";
import { parseManagedSettings } from "./managedSettings";

export interface Schema {
  $ref?: string; type?: string; const?: unknown; enum?: unknown[]; properties?: Record<string, Schema>;
  required?: string[]; items?: Schema; oneOf?: Schema[]; minimum?: number; maximum?: number;
  minLength?: number; maxLength?: number; minItems?: number; maxItems?: number; uniqueItems?: boolean; pattern?: string;
}
export const schema = schemaJson as Schema;
export type Config = Record<string, unknown>;
export function resolveSchema(node: Schema): Schema {
  return node.$ref ? schemaJson.$defs[node.$ref.split("/").pop()!] as Schema : node;
}
export function schemaErrors(value: unknown, source: Schema = schema, path = "config"): string[] {
  const node = resolveSchema(source);
  const errors: string[] = [];
  const fail = (message: string) => errors.push(`${path}: ${message}`);
  if (node.oneOf) {
    if (node.oneOf.filter(option => !schemaErrors(value, option, path).length).length !== 1) fail("Use 1–100 or off.");
    return errors;
  }
  if ("const" in node && value !== node.const) fail(`Use ${node.const}.`);
  if (node.enum && !node.enum.includes(value)) fail("Choose a listed value.");
  if (node.type === "object") {
    if (!value || typeof value !== "object" || Array.isArray(value)) return [`${path}: Use an object.`];
    const object = value as Config;
    for (const key of node.required ?? []) if (!(key in object)) fail(`${key} is required.`);
    for (const [key, child] of Object.entries(node.properties ?? {})) {
      if (key in object) errors.push(...schemaErrors(object[key], child, `${path}.${key}`));
    }
  } else if (node.type === "array") {
    if (!Array.isArray(value)) return [`${path}: Use a list.`];
    if (value.length < node.minItems) fail(`Minimum ${node.minItems} items.`);
    if (value.length > node.maxItems) fail(`Maximum ${node.maxItems} items.`);
    if (node.uniqueItems && new Set(value.map(item => JSON.stringify(item))).size !== value.length) fail("Remove duplicates.");
    value.forEach((item, index) => errors.push(...schemaErrors(item, node.items!, `${path}[${index + 1}]`)));
  } else if (node.type === "string") {
    if (typeof value !== "string") return [`${path}: Use text.`];
    if (value.length < node.minLength || value.length > node.maxLength) fail("Check text length.");
    if (node.pattern && !new RegExp(node.pattern).test(value)) fail("Check the format.");
  } else if (node.type === "number" || node.type === "integer") {
    if (typeof value !== "number" || !Number.isFinite(value) || (node.type === "integer" && !Number.isInteger(value))) fail("Use a valid number.");
    else if (value < node.minimum || value > node.maximum) fail(`Use ${node.minimum ?? 0}–${node.maximum ?? "∞"}.`);
  } else if (node.type === "boolean" && typeof value !== "boolean") fail("Choose true or false.");
  return errors;
}
export function validateConfig(config: unknown): string[] {
  const errors = schemaErrors(config);
  const weather = (config as Config)?.weather as Config | undefined;
  if (weather?.enabled === true && !weather.place) errors.push("weather.place: Place is required when weather is enabled.");
  const admin = (config as Config)?.admin;
  if (admin && typeof admin === "object" && "pin" in admin) errors.push("admin: Remove plaintext PIN.");
  if (!parseManagedSettings(JSON.stringify(config))) errors.push("OpenPanel parser: Config rejected. Check field values.");
  return errors;
}
export function importConfig(raw: string): Config {
  let config: unknown;
  try { config = JSON.parse(raw); } catch { throw new Error("Invalid JSON."); }
  const errors = validateConfig(config);
  if (errors.length) throw new Error(errors.join("\n"));
  return config as Config;
}
export function outputs(config: unknown) {
  const errors = validateConfig(config);
  if (errors.length) throw new Error(errors.join("\n"));
  return { filename: "openpanel-managed.json", file: JSON.stringify(config, null, 2) + "\n",
    key: "openpanel_config", mdm: JSON.stringify(config) };
}
export async function createPinHash(pin: string): Promise<string> {
  const salt = randomSaltHex();
  return `pbkdf2-sha256:${salt}:${await deriveHash(pin, salt)}`;
}
export type Mdm = "arborxr" | "headwind" | "generic";
export function deliverySteps(mdm: Mdm): string[] {
  if (mdm === "generic") return ["Open your MDM’s managed app configuration for OpenPanel.", "Set the string key openpanel_config: paste the one-line JSON.", "Or host the JSON at an https link and set the string key openpanel_config_url to that link.", "Save and apply the app configuration to your devices."];
  return ["Download openpanel-managed.json.",
    mdm === "arborxr" ? "ArborXR: push the file to Android/media/com.orgista.openpanel/openpanel-managed.json."
      : "Headwind MDM: deliver the file to Android/media/com.orgista.openpanel/openpanel-managed.json (verify file delivery in your deployment).",
    "Open or resume OpenPanel."];
}
