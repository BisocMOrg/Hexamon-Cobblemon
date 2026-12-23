import assert from 'node:assert/strict';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { gzipSync, gunzipSync } from 'node:zlib';
import { withShowdown } from './showdown.mjs';
import revisions from './showdown-revisions.json' with { type: 'json' };
import catalog from '../e2e/catalog.json' with { type: 'json' };

const output = resolve(import.meta.dirname, '../core/src/main/resources/hexamon');
const standard = entry => entry.exists && !entry.isNonstandard;

// VgcRoster reads one bit per move in the regulation's sorted move list.
// A pre-evolution can teach a move, but its source still has to be legal in this generation.
function moveMask(dex, species, moves, minSourceGen) {
  const learned = new Set();
  for (const { learnset } of dex.species.getFullLearnset(species.id)) {
    for (const [id, sources] of Object.entries(learnset)) {
      if (sources.some(source => minSourceGen <= Number(source[0]) && Number(source[0]) <= dex.gen)) {
        learned.add(id);
      }
    }
  }
  const bytes = Buffer.alloc(Math.ceil(moves.length / 8));
  moves.forEach((move, index) => {
    if (learned.has(move.id) || (learned.has('sketch') && !move.flags.nosketch)) {
      bytes[index >> 3] |= 1 << (index & 7);
    }
  });
  return bytes.toString('base64');
}

function roster(Dex, id) {
  const format = Dex.formats.get(id);
  assert(format.exists && format.id === id && format.gameType === 'doubles', id);
  const dex = Dex.forFormat(format);
  const rules = dex.formats.getRuleTable(format);
  const entry = catalog.formats.find(item => item.id === id);
  assert.equal(dex.gen, entry.generation, id);
  assert.equal(rules.pickedTeamSize, 4, id);
  assert.equal(rules.adjustLevel || rules.adjustLevelDown, 50, id);
  assert(rules.has('speciesclause') && rules.has('itemclause'), id);
  assert.equal([...rules.complexTeamBans.values()].length, 0, id);

  const moves = dex.moves.all()
    .filter(move => standard(move) && !move.isZ && !move.isMax && !rules.isBanned('move:' + move.id))
    .sort((a, b) => a.id < b.id ? -1 : a.id > b.id ? 1 : 0);
  const items = dex.items.all()
    .filter(item => standard(item) && !rules.isBanned('item:' + item.id))
    .map(item => item.id).sort();

  const species = {};
  const restricted = [];
  for (const mon of dex.species.all()) {
    if (!standard(mon) || mon.battleOnly || rules.isBannedSpecies(mon)) continue;
    if (rules.isRestrictedSpecies(mon)) restricted.push(mon.id);
    const abilities = Object.values(mon.abilities).map(name => dex.toID(name))
      .filter(ability => ability && !rules.isBanned('ability:' + ability));
    species[mon.id] = {
      base: dex.toID(mon.baseSpecies),
      abilities: [...new Set(abilities)].sort(),
      moveMask: moveMask(dex, mon, moves, rules.minSourceGen),
    };
  }

  // Older snapshots use an array here and newer ones use a Map. Both expose the same ban tuples.
  const bannedSets = [...rules.complexBans.values()].map(([, , limit, parts]) => {
    assert.equal(limit, 0, id);
    return parts;
  });
  return {
    levelCap: Boolean(rules.adjustLevelDown),
    restrictedLimit: rules.has('limittworestricted') ? 2 : Number(rules.has('limitonerestricted')),
    restricted: restricted.sort(),
    species,
    bannedSets,
    moves: moves.map(move => move.id),
    items,
  };
}

const formats = revisions.flatMap(source => source.formats);
assert.deepEqual(formats.sort(), catalog.formats.map(f => f.id).sort(), 'Expected one source per fixture format');

const profiles = {};
const licenses = new Set();
for (const source of revisions) {
  await withShowdown(source, (dex, license) => {
    licenses.add(license);
    for (const id of source.formats) {
      profiles[id] = roster(dex, id);
      console.log(id, Object.keys(profiles[id].species).length, 'species');
    }
  });
}

const sources = revisions.map(s => s.revision + '\n  ' + s.formats.join(', ')).join('\n\n');
const notice = [
  'VGC roster data generated from the public Pokémon Showdown simulator.\nhttps://github.com/smogon/pokemon-showdown',
  'Source revisions and format IDs:',
  sources,
  ...licenses,
].join('\n\n') + '\n';

const data = Buffer.from(JSON.stringify(profiles));
const rulesPath = resolve(output, 'vgc.json.gz');
const noticePath = resolve(output, 'NOTICE.txt');
if (process.argv.includes('--check')) {
  assert(gunzipSync(readFileSync(rulesPath)).equals(data), 'Bundled VGC rules are out of date');
  assert.equal(readFileSync(noticePath, 'utf8'), notice, 'Showdown notices are out of date');
} else {
  writeFileSync(rulesPath, gzipSync(data, { level: 9 }));
  writeFileSync(noticePath, notice);
}
