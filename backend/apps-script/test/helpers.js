// Apps Script shares one global scope across files. Jest doesn't, so expose
// the cross-file globals that a module under test uses.
const util = require('../src/Util');
const schema = require('../src/Schema');

Object.assign(global, util, schema);

module.exports = { util, schema };
