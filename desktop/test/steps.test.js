'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Steps = require('../src/lib/steps');
const Agent = require('../src/lib/agent');

test('tool calls become plain human step rows, never tool names or raw JSON', () => {
  const rows = [
    [{ name: 'open_url', args: { url: 'https://www.insa.com/menu' } }, /^Opening page: insa\.com menu$/],
    [{ name: 'open_url', args: { url: 'https://www.google.com/search?q=INSA+Willoughby+Hills+flower+menu' } }, /^Searching the web for: INSA Willoughby Hills flower menu$/],
    [{ name: 'read_page', args: {} }, /^Reading the page$/],
    [{ name: 'remember', args: { text: 'likes tea' } }, /^Saving a note$/],
    [{ name: 'spawn_agent', args: { name: 'helper1', brief: 'x' } }, /^Asking the team$/],
    [{ name: 'write_file', args: { name: 'notes.txt', text: 'x' } }, /^Writing a note: notes\.txt$/],
    [{ name: 'make_image', args: { prompt: 'a rook on a blue board' } }, /^Making the picture: a rook on a blue board$/],
    [{ name: 'click', args: { target: 'Add to cart' } }, /^Tapping: Add to cart$/],
    [{ name: 'set_timer', args: { when: 'at 3pm', what: 'call the lawyer' } }, /^Setting a timer: call the lawyer$/],
  ];
  for (const [call, pattern] of rows) {
    const label = Steps.stepLabel(call);
    assert.match(label, pattern);
    assert.equal(label.includes('{'), false, 'no raw JSON: ' + label);
    assert.equal(label.includes(call.name), false, 'no tool name: ' + label);
  }
  // Unknown tools still get a human label, not the tool name.
  const unknown = Steps.stepLabel({ name: 'mystery_tool', args: { a: 1 } });
  assert.equal(unknown, 'Working on the next step');
  assert.equal(unknown.includes('mystery_tool'), false);
});

test('result lines are short and readable, including failures', () => {
  assert.equal(Steps.resultLine('open_url', true, 'URL: https://insa.com/menu\nTitle: INSA Menu\nSome text'), 'Page loaded: INSA Menu');
  assert.equal(Steps.resultLine('list_files', true, '- a.txt\n- b.txt\n- c.txt\n- d.txt'), 'Found 4 items');
  assert.equal(Steps.resultLine('read_page', false, 'Error: timeout'), 'That page failed to load. Trying another.');
  assert.equal(Steps.resultLine('remember', false, 'Error: memory is off'), 'That did not work: memory is off');
  assert.equal(Steps.resultLine('remember', true, 'Remembered: Corbin likes tea'), 'Saved');
});

test('parseReply keeps the model thinking and the agent passes it to the step', async () => {
  const parsed = Agent.parseReply('{"tool":"open_url","args":{"url":"https://example.com"},"thinking":"I need the exact page title"}');
  assert.equal(parsed.type, 'tool');
  assert.equal(parsed.call.name, 'open_url');
  assert.equal(parsed.call.thinking, 'I need the exact page title');
  // A plain call with no thinking has no thinking property.
  const plain = Agent.parseReply('{"tool":"read_page","args":{}}');
  assert.equal(Object.prototype.hasOwnProperty.call(plain.call, 'thinking'), false);
  // reason works too.
  const reason = Agent.parseReply('{"tool":"read_page","args":{},"reason":"Check the page"}');
  assert.equal(reason.call.thinking, 'Check the page');

  const seen = [];
  const replies = ['{"tool":"open_url","args":{"url":"https://example.com"},"thinking":"I need the exact page title"}', 'The title is Example Domain.'];
  const out = await Agent.run({
    endpoints: [{ provider: 'gemini', displayName: 'Gemini', baseUrl: 'https://x', key: 'k', model: 'm' }],
    system: 's', history: [{ role: 'user', content: 'open example.com' }],
    tools: { run: async () => ({ ok: true, text: 'URL: https://example.com\nTitle: Example Domain' }) },
    chatImpl: async () => replies.shift(),
    onStepStart: (label, info) => seen.push({ label, info }),
    onStepEnd: (label, ok, text, file, info) => seen.push({ label, ok, info }),
  });
  assert.equal(out, 'The title is Example Domain.');
  assert.equal(seen.length, 2);
  assert.equal(seen[0].label, 'Opening page: example.com');
  assert.equal(seen[0].info.thinking, 'I need the exact page title');
  assert.match(seen[0].info.raw, /open_url/);
  assert.equal(seen[1].info.resultLine, 'Page loaded: Example Domain');
});
