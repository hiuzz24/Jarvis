import { test } from 'node:test';
import assert from 'node:assert/strict';
import { providerForModel, modelDisplayName } from '../models/ai-models.ts';
test('only DeepSeek is selectable; historical metadata remains readable', () => {
 assert.equal(providerForModel('deepseek-flash'),'deepseek');
 for (const id of ['mock-fixed','qwen-plus-character','gemini-4-hydrogen','openai/gpt-oss-120b','some/model:free']) assert.throws(() => providerForModel(id));
 assert.equal(modelDisplayName('deepseek-flash'),'DeepSeek V4.1 Flash');
 assert.equal(modelDisplayName('historical-model'),'historical-model');
});
