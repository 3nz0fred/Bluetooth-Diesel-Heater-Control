// Writes core/src/test/resources/vectors/looks.json from the Windows app's theme engine, so Looks.kt can be checked against it,
// and copies the shaders of the live cutaway into the app's assets. Run it after changing looks.js or scene.js.
// Run from the android folder: node tools/gen_looks.js
const fs = require('fs'), path = require('path');
const L = require('../../heater_app/web/looks.js');
const cases = [];
for (const mode of ['light', 'dark', 'black']) for (const surface of ['glass', 'flat']) {
  for (const [colour, custom] of [...Object.keys(L.COLOURS).map((c) => [c, '']), ...['#ff0000', '#00ff00', '#0000ff', '#ffff00', '#000000', '#ffffff', '#12ab34', '#ff2bd6'].map((c) => ['custom', c])]) {
    const look = { mode, colour, surface, custom };
    cases.push({ look, out: L.make(look) });
  }
}
fs.writeFileSync(path.join(__dirname, '../core/src/test/resources/vectors/looks.json'), JSON.stringify({ cases }) + '\n');
console.log(cases.length + ' looks');

// The two shaders of the live cutaway are the Windows app's, word for word: copy them out of scene.js.
const scene = fs.readFileSync(path.join(__dirname, '../../heater_app/web/scene.js'), 'utf8').replace(/\r\n/g, '\n');
const out = path.join(__dirname, '../app/src/main/assets/scene');
fs.mkdirSync(out, { recursive: true });
for (const [name, file] of [['FS_SCENE', 'heater.frag'], ['FS_GLASS', 'glass.frag']]) {
  const m = scene.match(new RegExp(`const ${name} = \`([^\`]*)\``));
  if (!m) throw Error(`${name} not found in scene.js`);
  fs.writeFileSync(path.join(out, file), m[1] + '\n');
}
