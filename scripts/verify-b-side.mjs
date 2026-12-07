// 验收真实发行物，不使用测试 classpath；所有临时配置及插件仅写入隔离副本。
import {spawn, spawnSync} from 'node:child_process';
import {cpSync, mkdtempSync, readFileSync, writeFileSync, renameSync} from 'node:fs';
import {resolve, join} from 'node:path';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';

const source = resolve(process.argv[2] || 'dist/b-side');
const home = mkdtempSync(join(resolve('dist'), 'b-acceptance-'));
cpSync(source, home, {recursive: true});
const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin/java') : 'java';
const host = join(home, 'lib/gateway-cli-0.1.0-all.jar');
const upstreamJar = join(home, 'lib/mock-upstream-server-0.1.0-all.jar');
const plugin = join(home, 'plugins/gateway-provider-completion-0.1.0.jar');
const parked = join(home, 'plugins/completion.disabled');
const config = join(home, 'config/acceptance.yml');
const base = readFileSync(join(home, 'config/gateway.yml'), 'utf8');
const originalHash = createHash('sha256').update(readFileSync(host)).digest('hex');

function run(args, expected = 0) {
  const result = spawnSync(java, [`-Dapp.home=${home}`, '-jar', host, ...args,
    '--config', config, '--json'], {encoding: 'utf8', timeout: 12000});
  assert.equal(result.status, expected, `${args}: ${result.stderr}`);
  const output = expected === 0 ? result.stdout : result.stderr;
  assert.equal(output.trim().split(/\r?\n/).length, 1, output);
  if (expected === 0) assert.equal(result.stderr, '');
  return JSON.parse(output);
}

async function start(mode) {
  const child = spawn(java, ['-jar', upstreamJar, '--port', '0', '--mode', mode]);
  child.stderr.on('data', () => {});
  let output = '';
  const port = await new Promise((ok, fail) => {
    const timer = setTimeout(() => { child.kill(); fail(new Error('upstream startup timeout')); }, 8000);
    child.on('error', error => {clearTimeout(timer); fail(error);});
    child.on('exit', code => {clearTimeout(timer); fail(new Error(`upstream exited ${code}`));});
    child.stdout.on('data', data => {
      output += data;
      const match = /PORT=(\d+)/.exec(output);
      if (match) {clearTimeout(timer); ok(Number(match[1]));}
    });
  });
  return {child, port};
}

writeFileSync(config, base);
renameSync(plugin, parked);
assert.deepEqual(run(['providers']).map(provider => provider.id), ['mock']);
const args = ['chat', '--request', join(home, 'samples/request.json')];
const mock = run(args);
assert.equal(mock.text, '[mock] 收到 2 条消息，最后一条：Explain gateway');
assert.equal(mock.providerId, 'mock');
assert.equal(mock.finishReason, 'stop');
assert.deepEqual(mock.usage, {promptTokens: 0, completionTokens: 0});
assert.equal(run(['chat', '--message', '', '--provider', 'mock'], 3).code, 'INVALID_REQUEST');
assert.equal(run([...args, '--provider', 'completion'], 4).code, 'PROVIDER_NOT_FOUND');
renameSync(parked, plugin);
assert.deepEqual(run(['providers']).map(provider => provider.id), ['mock', 'completion']);

for (const [mode, status, code] of [['normal', 0], ['malformed', 5, 'INVALID_RESPONSE'],
  ['error500', 5, 'UPSTREAM_ERROR'], ['slow', 6, 'TIMEOUT']]) {
  const {child, port} = await start(mode);
  try {
    writeFileSync(config, base.replace('8099', String(port)));
    const request = mode === 'slow' ? join(home, 'samples/timeout.json') : join(home, 'samples/request.json');
    const result = run(['chat', '--request', request, '--provider', 'completion'], status);
    if (status === 0) {
      assert.equal(result.text, '[completion] SYSTEM: Be concise.\nUSER: Explain gateway');
      assert.equal(result.finishReason, 'stop');
      assert.equal(result.providerId, 'completion');
      assert.deepEqual(result.usage, {promptTokens: 7, completionTokens: 5});
      assert.match(result.requestId, /^[0-9a-f-]{36}$/);
    } else {
      assert.equal(result.code, code);
      assert.equal(result.retriable, mode === 'error500');
    }
  } finally { child.kill(); }
}
writeFileSync(config, base.replace(/(completion:\s*\n\s*enabled:) true/, '$1 false'));
assert.deepEqual(run(['providers']).map(provider => provider.id), ['mock']);
assert.equal(run([...args, '--provider', 'completion'], 4).code, 'PROVIDER_DISABLED');
renameSync(plugin, parked);
assert.equal(run([...args, '--provider', 'completion'], 4).code, 'PROVIDER_NOT_FOUND');
assert.equal(createHash('sha256').update(readFileSync(host)).digest('hex'), originalHash);
console.log('PASS: actual CLI + mock + completion, install/disable/remove, HTTP mapping, 500/malformed/timeout');
console.log(`Host SHA-256 unchanged: ${originalHash}`);
console.log(`Isolated acceptance copy: ${home}`);
