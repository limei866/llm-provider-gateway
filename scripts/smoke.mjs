import {spawn, spawnSync} from 'node:child_process';
import {readFileSync, writeFileSync, copyFileSync, unlinkSync, existsSync} from 'node:fs';
import {resolve, join} from 'node:path';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';

const home = resolve(process.argv[2] || 'dist/gateway');
const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', 'java') : 'java';
const plugin = join(home, 'plugins/gateway-provider-completion-0.1.0.jar');
const config = join(home, 'config/smoke.yml');
const core = join(home, 'lib/gateway-core-0.1.0.jar');
const hash = () => createHash('sha256').update(readFileSync(core)).digest('hex');
const before = hash();
const base = readFileSync(join(home, 'config/gateway.yml'), 'utf8');
function run(args, code = 0) {
  const p = spawnSync(java, ['-Dfile.encoding=UTF-8', `-Dapp.home=${home}`, '-cp', join(home, 'lib/*'),
    'io.llmgw.cli.Main', ...args, '--config', config, '--json'], {encoding: 'utf8', timeout: 10000});
  assert.equal(p.status, code, `${args}: ${p.stderr}`);
  return JSON.parse(code === 0 ? p.stdout : p.stderr);
}
async function upstream(mode) {
  const child = spawn(java, ['-cp', join(home, 'lib/*'), 'io.llmgw.upstream.Main', '--port', '0', '--mode', mode]);
  let output = '';
  const port = await new Promise((ok, fail) => {
    const timer = setTimeout(() => { child.kill(); fail(new Error('upstream startup timeout')); }, 5000);
    child.on('error', e => {clearTimeout(timer); fail(e);});
    child.on('exit', code => {clearTimeout(timer); fail(new Error(`upstream exited ${code}`));});
    child.stdout.on('data', data => {
      output += data;
      const match = /PORT=(\d+)/.exec(output);
      if (match) {clearTimeout(timer); ok(Number(match[1]));}
    });
  });
  return {child, port};
}
if (existsSync(plugin)) throw new Error('Use a fresh distribution without the completion plugin');
try {
  writeFileSync(config, base);
  assert.deepEqual(run(['providers']).map(p => p.id), ['mock']);
  const request = ['chat', '--request', join(home, 'examples/request.json')];
  const mock = run(request);
  assert.equal(mock.providerId, 'mock');
  assert.equal(mock.text, '[mock] 收到 2 条消息，最后一条：Explain gateway');
  assert.equal(run(['chat', '--message', 'x', '--max-tokens', '3']).finishReason, 'length');
  assert.equal(run(['chat', '--message', ''], 3).code, 'INVALID_REQUEST');
  assert.equal(run(['chat', '--message', 'x', '--provider', 'missing'], 4).code, 'PROVIDER_NOT_FOUND');
  copyFileSync(resolve('gateway-provider-completion/target/gateway-provider-completion-0.1.0.jar'), plugin);
  assert.equal(run(['providers']).length, 2);
  for (const [mode, code, error] of [['normal', 0], ['malformed', 5, 'INVALID_RESPONSE'],
    ['error500', 5, 'UPSTREAM_ERROR'], ['slow', 6, 'TIMEOUT']]) {
    const {child, port} = await upstream(mode);
    try {
      writeFileSync(config, base.replace('8099', String(port)));
      const response = run([...request, '--provider', 'completion', '--timeout-ms', '1000'], code);
      if (code === 0) {
        assert.equal(response.text, '[completion] local protocol response');
        assert.equal(response.finishReason, 'stop');
        assert.deepEqual(response.usage, {promptTokens: 7, completionTokens: 5});
        assert.equal(response.providerId, 'completion');
      } else assert.equal(response.code, error);
    } finally { child.kill(); }
  }
  writeFileSync(config, base.replace('completion:\n    enabled: true', 'completion:\n    enabled: false'));
  assert.equal(run(['providers']).length, 1);
  assert.equal(run([...request, '--provider', 'completion'], 4).code, 'PROVIDER_DISABLED');
  assert.equal(hash(), before);
  unlinkSync(plugin);
  assert.equal(run(['providers']).length, 1);
  console.log('PASS: mock, input boundary, plugin attach/disable/remove, mapping, HTTP 500, malformed, timeout; core JAR SHA-256 unchanged');
} finally {
  if (existsSync(plugin)) unlinkSync(plugin);
  if (existsSync(config)) unlinkSync(config);
}
