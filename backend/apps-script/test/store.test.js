const { headerIndex, rowToObj, objToRow, patchRow } = require('../src/Store');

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

test('patchRow changes only the given columns', () => {
  expect(patchRow(H, ['u_1', 'Asha', 'active'], { status: 'deleted' })).toEqual(['u_1', 'Asha', 'deleted']);
});

test('patchRow rejects unknown columns', () => {
  expect(() => patchRow(H, ['u_1', 'A', 'x'], { nope: 1 })).toThrow('unknown column: nope');
});
