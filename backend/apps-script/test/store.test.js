const { headerIndex, rowToObj, objToRow, toCell, columnRuns } = require('../src/Store');

const H = ['user_id', 'name', 'status'];

test('headerIndex maps names to positions and skips blank trailing columns', () => {
  expect(headerIndex(['a', 'b', ''])).toEqual({ a: 0, b: 1 });
});

test('headerIndex rejects duplicate headers', () => {
  expect(() => headerIndex(['a', 'b', 'a'])).toThrow('duplicate header: a');
});

test('rowToObj / objToRow round-trip by header name', () => {
  const obj = { user_id: 'u_1', name: 'Asha', status: 'active' };
  expect(objToRow(H, obj)).toEqual(['u_1', 'Asha', 'active']);
  expect(rowToObj(H, ['u_1', 'Asha', 'active'])).toEqual(obj);
});

test('objToRow ignores unknown keys and blanks missing/null ones, keeps 0 and false', () => {
  expect(objToRow(H, { name: 'A', extra: 1, status: null })).toEqual(['', 'A', '']);
  expect(objToRow(['n', 'b'], { n: 0, b: false })).toEqual([0, false]);
});

test('toCell quote-prefixes non-empty strings only', () => {
  expect(toCell('0123')).toBe("'0123");
  expect(toCell('')).toBe('');
  expect(toCell(null)).toBe('');
  expect(toCell(0)).toBe(0);
  expect(toCell(false)).toBe(false);
});

test('columnRuns skips excluded and blank headers', () => {
  expect(columnRuns(['a', 'b', 'big', 'c', '', 'd'], ['big'])).toEqual([[0, 1], [3, 3], [5, 5]]);
  expect(columnRuns(['a', 'b'])).toEqual([[0, 1]]);
});
