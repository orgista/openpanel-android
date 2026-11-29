import { createPinHash, deliverySteps, importConfig, outputs, resolveSchema, schema, validateConfig, type Config, type Mdm, type Schema } from "./config";
import "./style.css";

const element = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const form = element<HTMLFormElement>("settings");
const pin = element<HTMLInputElement>("pin");
const download = element<HTMLButtonElement>("download");
const copy = element<HTMLButtonElement>("copy");
const mdmOutput = element<HTMLTextAreaElement>("mdm-output");
let readConfig: () => Config;
let hashing = false;
const names: Record<string, string> = {
  seasons: "Seasons", wallpapers: "Wallpapers", tablet: "Tablet", name: "Name", icon: "Icon", color: "Wallpaper colour", lockScreen: "Lock screen",
  clockStyle: "Clock style", background: "Background", weather: "Weather", place: "Place", enabled: "Enabled",
  unit: "Unit", region: "Region", country: "Country", latitude: "Latitude", longitude: "Longitude",
  links: "Links", title: "Title", url: "URL", youtubeChannels: "YouTube channels", timeLimits: "Time limits",
  earnedCapMinutes: "Daily earned cap", quizzes: "Quizzes", reward: "Reward (min)",
  questions: "Questions", q: "Question", answers: "Answers", correct: "Correct answer index",
  weekdayMinutes: "Weekday minutes", weekendMinutes: "Weekend minutes", downtime: "Downtime", from: "From",
  until: "Until", apps: "Apps", hidden: "Hidden", allowed: "Allowed", volumeCap: "Volume limit (%) or off",
  catalogs: "Catalogs", notificationSound: "Notification sound", profile: "Profile", revision: "Revision",
  admin: "Admin", pinHash: "PIN hash", kiosk: "Kiosk", screenSaverMinutes: "Screen saver minutes",
  youtubeSameChannelRecommendations: "Same channel recommendations", youtubeRecommendAfter: "Recommend after videos (0 = off)",
  youtubeAutoplay: "Autoplay next video", library: "Show Books & Audio on Home",
};
function optionLabel(option: unknown): string {
  if (typeof option === "boolean") return option ? "On" : "Off";
  const text = String(option).replace(/[-_]/g, " ");
  return text.charAt(0).toUpperCase() + text.slice(1);
}
function button(text: string, action: () => void): HTMLButtonElement {
  const node = document.createElement("button");
  node.type = "button";
  node.textContent = text;
  node.onclick = action;
  return node;
}
function field(source: Schema, value: unknown, title: string, required = false): { node: HTMLElement; read: () => unknown } {
  const spec = resolveSchema(source);
  const node = document.createElement("fieldset");
  const legend = document.createElement("legend");
  node.append(legend);
  const include = document.createElement("input");
  include.type = "checkbox";
  include.checked = required || value !== undefined;
  include.disabled = required;
  const label = document.createElement("label");
  label.append(include, document.createTextNode(title));
  legend.append(label);
  const body = document.createElement("div");
  node.append(body);
  const toggle = () => { body.hidden = !include.checked; };
  include.addEventListener("change", toggle);
  toggle();
  let readValue: () => unknown;
  if (spec.type === "object") {
    const original = value && typeof value === "object" && !Array.isArray(value) ? value as Config : {};
    const fields = Object.entries(spec.properties ?? {}).map(([key, child]) => {
      const control = field(child, original[key], names[key] ?? key, spec.required?.includes(key));
      body.append(control.node);
      return { key, ...control };
    });
    readValue = () => {
      const result = { ...original };
      for (const child of fields) {
        const current = child.read();
        if (current === undefined) delete result[child.key];
        else result[child.key] = current;
      }
      return result;
    };
  } else if (spec.type === "array") {
    const list = document.createElement("div");
    const rows: { node: HTMLElement; read: () => unknown }[] = [];
    const add = (item: unknown) => {
      const row = field(spec.items!, item, `${title} item`, true);
      row.node.append(button("Remove item", () => {
        rows.splice(rows.indexOf(row), 1);
        row.node.remove();
        update();
      }));
      rows.push(row);
      list.append(row.node);
    };
    if (Array.isArray(value)) value.forEach(add);
    body.append(list, button("Add item", () => { add(undefined); update(); }));
    readValue = () => rows.map(row => row.read());
  } else {
    let input: HTMLInputElement | HTMLSelectElement;
    if (spec.enum || spec.type === "boolean") {
      input = document.createElement("select");
      for (const option of spec.enum ?? [true, false]) {
        const node = document.createElement("option");
        node.value = String(option);
        node.textContent = optionLabel(option);
        input.append(node);
      }
      input.value = String(value ?? spec.enum?.[0] ?? true);
    } else {
      input = document.createElement("input");
      input.type = spec.type === "number" || spec.type === "integer" ? "number" : "text";
      input.step = spec.type === "integer" ? "1" : "any";
      if (spec.minimum !== undefined) input.min = String(spec.minimum);
      if (spec.maximum !== undefined) input.max = String(spec.maximum);
      input.value = value === undefined ? "" : String(value);
      if (title === "PIN hash") input.readOnly = true;
    }
    input.setAttribute("aria-label", title);
    body.append(input);
    readValue = () => {
      if (spec.type === "boolean") return input.value === "true";
      if (spec.type === "number" || spec.type === "integer" || (spec.oneOf && input.value !== "off")) return input.value === "" ? null : Number(input.value);
      return input.value;
    };
  }
  return { node, read: () => include.checked ? readValue() : undefined };
}
function render(config: Config) {
  form.replaceChildren();
  const root = field({ ...schema, properties: Object.fromEntries(Object.entries(schema.properties!).filter(([key]) => key !== "version")) }, config, "Settings", true);
  form.append(root.node);
  readConfig = () => ({ ...root.read() as Config, version: 2 });
  update();
}
const icons = ["🐈", "🐕", "🐇", "🐦", "🐟", "🚀", "⭐", "☀", "☾", "🌸", "🌳", "🚗", "🚲", "♫", "🎮", "🎨"];
function update() {
  const config = readConfig();
  const errors = validateConfig(config);
  if (hashing || pin.value) errors.push(hashing ? "Hashing PIN…" : "Set PIN hash to include the new PIN.");
  element("errors").replaceChildren(...errors.map(error => {
    const item = document.createElement("li"); item.textContent = error; return item;
  }));
  download.disabled = copy.disabled = errors.length > 0;
  mdmOutput.value = errors.length ? "" : outputs(config).mdm;
  element("valid").textContent = errors.length ? "" : "Valid config";
  const tablet = config.tablet as Config | undefined;
  const lock = config.lockScreen as Config | undefined;
  const preview = element("preview");
  preview.style.backgroundColor = lock?.background === "black" ? "#16191c" : String(tablet?.color ?? "#597a96");
  element("preview-name").textContent = String(tablet?.name ?? "OpenPanel");
  element("preview-icon").textContent = icons[(schema.properties!.tablet.properties!.icon.enum as string[]).indexOf(String(tablet?.icon ?? "rocket"))] ?? "";
  element("preview-time").textContent = lock?.clockStyle === "analog" ? "◷" : "09:41";
  preview.style.opacity = lock?.enabled === false ? "0.5" : "1";
}
form.addEventListener("input", update);
form.addEventListener("change", update);
form.addEventListener("submit", event => event.preventDefault());
function load(raw: string) {
  try {
    const config = importConfig(raw);
    pin.value = "";
    render(config);
    element("import-status").textContent = "Loaded";
  } catch (error) {
    element("import-status").textContent = (error as Error).message;
  }
}
element("load").onclick = () => load(element<HTMLTextAreaElement>("import").value);
element<HTMLInputElement>("file").onchange = async event => {
  const file = (event.target as HTMLInputElement).files?.[0];
  if (!file) return;
  try { load(await file.text()); } catch { element("import-status").textContent = "File could not be read."; }
};
pin.oninput = update;
element("hash").onclick = async () => {
  if (!/^[0-9]+$/.test(pin.value)) { element("pin-status").textContent = "Enter a numeric PIN."; return; }
  const hashButton = element<HTMLButtonElement>("hash");
  hashButton.disabled = pin.disabled = hashing = true;
  update();
  try {
    const hash = await createPinHash(pin.value);
    const config = readConfig();
    config.admin = { ...config.admin as Config, pinHash: hash };
    pin.value = "";
    render(config);
    element("pin-status").textContent = "PIN hash set";
  } catch { element("pin-status").textContent = "PIN hashing unavailable. Use a browser with WebCrypto."; }
  finally { hashButton.disabled = pin.disabled = hashing = false; update(); }
};
download.onclick = () => {
  const result = outputs(readConfig());
  const url = URL.createObjectURL(new Blob([result.file], { type: "application/json" }));
  const link = document.createElement("a");
  link.href = url; link.download = result.filename; link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
};
copy.onclick = async () => {
  mdmOutput.select();
  try {
    if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(mdmOutput.value);
    else if (!document.execCommand("copy")) throw new Error("Copy unavailable");
    element("copy-status").textContent = "Copied";
  } catch { element("copy-status").textContent = "Select the JSON and copy manually."; }
};
function showSteps() {
  element("steps").replaceChildren(...deliverySteps(element<HTMLSelectElement>("mdm").value as Mdm).map(step => {
    const item = document.createElement("li"); item.textContent = step; return item;
  }));
}
element("mdm").onchange = showSteps;
render({ version: 2 });
showSteps();
