import test from 'node:test';
import assert from 'node:assert/strict';
import { optionalSecret } from '../server-common.js';

test('credential validation preserves authorization keys with a period without guessing their prefix', () => {
  const newer = 'AQ.' + 'testCredential'.repeat(3);
  const classic = 'AIza' + 'testCredential'.repeat(3);
  assert.equal(optionalSecret(newer), newer);
  assert.equal(optionalSecret(classic), classic);
  assert.throws(() => optionalSecret(newer + '\r\nInjected: value'));
});
