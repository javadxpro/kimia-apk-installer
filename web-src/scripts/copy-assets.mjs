// Copies static web assets (index.html, styles.css) into the Android assets.
// Fonts are already committed under app/src/main/assets/web/fonts.
import { copyFileSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const webSrc = join(here, '..');
const outDir = join(webSrc, '..', 'app', 'src', 'main', 'assets', 'web');

mkdirSync(join(outDir, 'css'), { recursive: true });
copyFileSync(join(webSrc, 'index.html'), join(outDir, 'index.html'));
copyFileSync(join(webSrc, 'styles.css'), join(outDir, 'css', 'styles.css'));
console.log('web assets copied to', outDir);
