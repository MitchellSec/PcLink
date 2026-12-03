#!/usr/bin/env node
// Generates raster icons from the SVG sources in assets/branding.
//
//   npm run icons            (from website/)
//
// Outputs (committed to git):
//   assets/icons/pclink-{16..512}.png   app icon (dark tile), 16 px uses the pixel-fitted glyph
//   assets/icons/logo-mark-{16..512}.png transparent mark for light backgrounds
//   assets/icons/tray-{16,32}.png        tray glyph, light ink (dark taskbar)
//   assets/icons/tray-light-taskbar-{16,32}.png
//   assets/icons/pclink.ico              multi-size Windows icon (16, 24, 32, 48, 64, 128, 256)
//   website/public/*                     favicon.svg, favicon-32.png, apple-touch-icon.png, logo svgs
import { readFile, writeFile, mkdir, copyFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { Resvg } from '@resvg/resvg-js';
import * as pngToIcoModule from 'png-to-ico';

const pngToIco = pngToIcoModule.default?.default ?? pngToIcoModule.default ?? pngToIcoModule.imagesToIco;

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..', '..');
const branding = path.join(root, 'assets', 'branding');
const icons = path.join(root, 'assets', 'icons');
const publicDir = path.join(root, 'website', 'public');

const SIZES = [16, 32, 48, 64, 128, 256, 512];
const ICO_SIZES = [16, 24, 32, 48, 64, 128, 256];

async function svg(name) {
  return readFile(path.join(branding, name), 'utf8');
}

function render(svgText, size) {
  const resvg = new Resvg(svgText, {
    fitTo: { mode: 'width', value: size },
    background: 'rgba(0,0,0,0)',
    shapeRendering: 2, // geometricPrecision
  });
  return resvg.render().asPng();
}

async function main() {
  await mkdir(icons, { recursive: true });
  await mkdir(publicDir, { recursive: true });

  const appIcon = await svg('app-icon.svg');
  const appIconSmall = await svg('app-icon-small.svg');
  const mark = await svg('logo-mark.svg');
  const tray = await svg('tray-icon.svg');
  const trayLight = await svg('tray-icon-light-taskbar.svg');

  // Below 32 px the full mark loses its gaps, so the pixel-fitted glyph is used instead.
  const appFor = (size) => (size < 32 ? appIconSmall : appIcon);

  const written = [];
  const out = async (file, buf) => {
    await writeFile(file, buf);
    written.push(path.relative(root, file));
  };

  for (const size of SIZES) {
    await out(path.join(icons, `pclink-${size}.png`), render(appFor(size), size));
    await out(path.join(icons, `logo-mark-${size}.png`), render(mark, size));
  }
  for (const size of [16, 32]) {
    await out(path.join(icons, `tray-${size}.png`), render(tray, size));
    await out(path.join(icons, `tray-light-taskbar-${size}.png`), render(trayLight, size));
  }

  if (typeof pngToIco !== 'function') throw new Error('png-to-ico export not found');
  const icoLayers = ICO_SIZES.map((size) => render(appFor(size), size));
  await out(path.join(icons, 'pclink.ico'), await pngToIco(icoLayers));

  // Website assets
  await copyFile(path.join(branding, 'favicon.svg'), path.join(publicDir, 'favicon.svg'));
  written.push('website/public/favicon.svg');
  await out(path.join(publicDir, 'favicon-32.png'), render(appIcon, 32));
  await out(path.join(publicDir, 'apple-touch-icon.png'), render(appIcon, 180));
  await out(path.join(publicDir, 'icon-512.png'), render(appIcon, 512));
  for (const f of ['logo-light.svg', 'logo-dark.svg']) {
    await copyFile(path.join(branding, f), path.join(publicDir, f));
    written.push(`website/public/${f}`);
  }

  console.log(`Generated ${written.length} files:\n  ${written.join('\n  ')}`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
