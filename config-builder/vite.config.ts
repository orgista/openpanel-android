import { Buffer } from "node:buffer";
import { defineConfig, type HtmlTagDescriptor } from "vite";

export default defineConfig(() => {
  let template: string;
  return {
    root: "config-builder",
    base: "./",
    publicDir: false,
    build: {
      outDir: "dist", emptyOutDir: true, assetsInlineLimit: Infinity, cssCodeSplit: false, modulePreload: false,
      rollupOptions: { output: { inlineDynamicImports: true } },
    },
    plugins: [{
      name: "builder-entry",
      transformIndexHtml: {
        order: "pre",
        handler(html) {
          template = html;
          return [{ tag: "script", attrs: { type: "module", src: "./main.ts" }, injectTo: "body" }];
        },
      },
    }, {
      name: "offline-html",
      transformIndexHtml: {
        order: "post",
        handler(_, { bundle }) {
          if (!bundle) return;
          const tags: HtmlTagDescriptor[] = [];
          for (const [name, entry] of Object.entries(bundle)) {
            if (entry.type === "chunk") {
              // A classic data script can run from file://; defer waits for the body.
              tags.push({ tag: "script", attrs: {
                defer: true, src: `data:text/javascript;base64,${Buffer.from(entry.code).toString("base64")}`,
              }, injectTo: "body" });
            } else if (name.endsWith(".css")) {
              tags.push({ tag: "link", attrs: {
                rel: "stylesheet", href: `data:text/css;base64,${Buffer.from(entry.source).toString("base64")}`,
              }, injectTo: "head" });
            }
          }
          // Rebuild from the entry template, before Vite added external asset tags.
          return { html: template, tags };
        },
      },
      enforce: "post",
      generateBundle(_, bundle) {
        for (const [name, entry] of Object.entries(bundle)) {
          if (entry.type === "chunk" || name.endsWith(".css")) delete bundle[name];
        }
        if (Object.keys(bundle).length !== 1 || bundle["index.html"]?.type !== "asset") {
          throw new Error("Builder must contain only HTML.");
        }
      },
    }],
  };
});
