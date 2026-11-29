import { defineConfig } from "vite";

export default defineConfig({
  root: "config-builder",
  base: "./",
  publicDir: false,
  build: {
    outDir: "dist", emptyOutDir: true, assetsInlineLimit: Infinity, cssCodeSplit: false, modulePreload: false,
    rollupOptions: { output: { inlineDynamicImports: true } },
  },
  plugins: [{
    name: "offline-html",
    enforce: "post",
    generateBundle(_, bundle) {
      const html = bundle["index.html"];
      if (html?.type !== "asset") throw new Error("Builder HTML missing.");
      let source = String(html.source);
      for (const [name, entry] of Object.entries(bundle)) {
        if (entry.type === "chunk") {
          // Inlined as a classic script, so it must run after the body is parsed.
          source = source.replace(/<script\b[^>]*src="[^"]+"[^>]*><\/script>/, "").replace("</body>", () =>
            `<script>${entry.code.replace(/<\/script/gi, "<\\/script")}</script>\n</body>`);
          delete bundle[name];
        } else if (name.endsWith(".css")) {
          source = source.replace(/<link\b[^>]*href="[^"]+\.css"[^>]*>/, () => `<style>${entry.source}</style>`);
          delete bundle[name];
        }
      }
      html.source = source;
      if (Object.keys(bundle).length !== 1) throw new Error("Builder must contain only HTML.");
    },
  }],
});
