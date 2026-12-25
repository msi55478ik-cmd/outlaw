// Lint config (lint.json): no-var, eqeqeq.
function applyDiscount(price, code) {
  var rate = 0;
  if (code == "TEN") {
    rate = 0.1;
  }
  if (price != null && rate > 0) {
    return Math.round(price * (1 - rate) * 100) / 100;
  }
  return price;
}

module.exports = { applyDiscount };
