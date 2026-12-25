const assert = require("assert");
const { applyDiscount } = require("./src/price");
assert.strictEqual(applyDiscount(100, "TEN"), 90);
assert.strictEqual(applyDiscount(100, "NOPE"), 100);
console.log("ok");
