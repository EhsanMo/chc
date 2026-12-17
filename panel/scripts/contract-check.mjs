// Validate chc output files against the contract schemas in ../contract/schema.
//
//   node scripts/contract-check.mjs [DIR ...]
//
// Each DIR holds some of audit.json, report.json, ranking.json (`chc audit -o DIR`), advice.json (`chc advise DIR`), graph.jsonl
// (`chc audit -o DIR` or `chc graph ROOT > DIR/graph.jsonl`) and methods.jsonl (`chc audit -o DIR`
// or `chc graph --methods ROOT > DIR/methods.jsonl`).
// Defaults to every directory under ../contract/fixtures. Exits 1 on any violation.
import Ajv from 'ajv';
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'contract');
const schemaDir = join(root, 'schema');
const files = ['audit', 'report', 'ranking', 'advice', 'graph', 'methods'];
// graph and methods are JSONL: the schema applies to each line.
const ext = (f) => (f === 'graph' || f === 'methods' ? 'jsonl' : 'json');

const ajv = new Ajv({ allErrors: true, strict: true, allowUnionTypes: true });
ajv.addSchema(JSON.parse(readFileSync(join(schemaDir, 'common.schema.json'), 'utf8')));
const validators = Object.fromEntries(
  files.map((f) => [f, ajv.compile(JSON.parse(readFileSync(join(schemaDir, `${f}.schema.json`), 'utf8')))]),
);

const fixtures = join(root, 'fixtures');
const dirs = process.argv.length > 2
  ? process.argv.slice(2)
  : readdirSync(fixtures).map((d) => join(fixtures, d));

let failed = 0;
for (const dir of dirs) {
  for (const f of files) {
    const path = join(dir, `${f}.${ext(f)}`);
    if (!existsSync(path)) continue;
    const text = readFileSync(path, 'utf8');
    const docs = ext(f) === 'jsonl'
      ? text.split('\n').filter((l) => l.trim()).map((l) => JSON.parse(l))
      : [JSON.parse(text)];
    const errors = [];
    docs.forEach((doc, i) => {
      if (!validators[f](doc)) {
        errors.push(...validators[f].errors.map((e) => ({ ...e, line: docs.length > 1 ? i + 1 : undefined })));
      }
    });
    console.log(`${errors.length ? 'FAIL' : 'ok  '} ${path}`);
    if (errors.length) {
      failed++;
      for (const e of errors.slice(0, 20)) {
        const where = e.line ? `line ${e.line} ` : '';
        console.log(`     ${where}${e.instancePath || '/'} ${e.message} ${JSON.stringify(e.params)}`);
      }
    }
  }
}
process.exit(failed ? 1 : 0);
