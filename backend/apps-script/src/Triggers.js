/**
 * Time-driven triggers (ARCHITECTURE §5.5), installed by setup().
 * Bodies arrive in later phases; they exist now so the triggers have a target.
 */

/** Daily 03:00 UTC: retention prune, member purge, invite expiry (Phase 2). */
function nightly() {
  console.log(JSON.stringify({ trigger: 'nightly', status: 'noop (Phase 2)' }));
}

/** Hourly: inactive-member check (Phase 3). */
function hourly() {
  console.log(JSON.stringify({ trigger: 'hourly', status: 'noop (Phase 3)' }));
}
