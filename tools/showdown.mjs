import { buildSync } from 'esbuild';
import { createHash } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { globSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join, resolve } from 'node:path';

const require = createRequire(import.meta.url);
const cache = resolve(import.meta.dirname, '../build/showdown');

/** Verify the archive on every run, including when it came from a previous download. */
async function archiveFor({ revision, sha256 }) {
  if (!/^[a-f0-9]{40}$/.test(revision)) throw new Error('Expected a full Showdown commit ID');
  const archive = join(cache, revision + '.tar.gz');
  let bytes;
  try {
    bytes = readFileSync(archive);
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
    const url = 'https://codeload.github.com/smogon/pokemon-showdown/tar.gz/' + revision;
    const response = await fetch(url, { signal: AbortSignal.timeout(90_000) });
    if (!response.ok) throw new Error('Showdown download failed: HTTP ' + response.status);
    bytes = Buffer.from(await response.arrayBuffer());
  }
  if (createHash('sha256').update(bytes).digest('hex') !== sha256) {
    throw new Error('Unexpected Showdown archive checksum for ' + revision);
  }
  writeFileSync(archive, bytes);
  return archive;
}

/**
 * Some older regulations were removed from Showdown as new ones came out. Load each format
 * with the rules, Pokédex and learnsets from the same revision.
 */
export async function withShowdown(source, useDex) {
  mkdirSync(cache, { recursive: true });
  const archive = await archiveFor(source);
  const directory = mkdtempSync(join(cache, 'source-'));
  try {
    execFileSync('tar', ['-xzf', archive, '-C', directory, '--strip-components=1']);
    const entryPoints = globSync(['sim/**/*.ts', 'lib/**/*.ts', 'config/formats.ts', 'data/**/*.ts', 'data/**/*.json'],
      { cwd: directory }).filter(name => !name.endsWith('.d.ts'));
    buildSync({
      absWorkingDir: directory,
      entryPoints,
      outbase: '.',
      outdir: 'dist',
      tsconfig: 'tsconfig.json',
      format: 'cjs',
      platform: 'node',
      loader: { '.json': 'copy' },
    });
    const { Dex } = require(join(directory, 'dist/sim/dex.js'));
    useDex(Dex, readFileSync(join(directory, 'LICENSE'), 'utf8').trim());
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}
