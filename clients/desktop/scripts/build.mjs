import { build } from "esbuild";
import { copyFile, mkdir, readFile, readdir, writeFile } from "node:fs/promises";

await mkdir("dist", { recursive: true });
const outputs = new Set(["index.html", "style.css", "logo.png", "app.js", "THIRD-PARTY.txt"]);
if (
  (await readdir("dist", { withFileTypes: true })).some((file) => !file.isFile() || !outputs.has(file.name))
)
  throw new Error("Unexpected files in dist. Check the output directory before packaging.");
await build({
  entryPoints: ["src/ui/main.tsx"],
  outfile: "dist/app.js",
  bundle: true,
  platform: "browser",
  format: "esm",
  target: "es2022",
  minify: true,
  legalComments: "eof",
  define: { "process.env.NODE_ENV": '"production"' },
});
for (const file of ["index.html", "style.css", "logo.png"]) {
  await copyFile("src/ui/" + file, "dist/" + file);
}
const notices = [];
for (const name of ["react", "react-dom", "scheduler", "@tauri-apps/api"]) {
  const root = "node_modules/" + name + "/";
  const { version } = JSON.parse(await readFile(root + "package.json", "utf8"));
  const license = await readFile(root + (name === "@tauri-apps/api" ? "LICENSE-MIT" : "LICENSE"), "utf8");
  notices.push(name + " " + version + "\n" + license);
}
await writeFile("dist/THIRD-PARTY.txt", notices.join("\n\n"));
