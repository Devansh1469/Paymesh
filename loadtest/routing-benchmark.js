// Same load, same fault, two routing strategies. Run through scripts/benchmark.ps1, which restarts
// the payment service with the strategy under test.
//
// Timeline (seconds): normal until DEGRADE_AT, alpha degraded until RESTORE_AT, then recovered.
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const PAYMENT_URL = __ENV.PAYMENT_URL || 'http://host.docker.internal:8080';
const PSP_URL = __ENV.PSP_URL || 'http://host.docker.internal:8082';
const STRATEGY = __ENV.STRATEGY || 'unknown';
const RATE = Number(__ENV.RATE || 20);
const DEGRADE_AT = Number(__ENV.DEGRADE_AT || 30);
const RESTORE_AT = Number(__ENV.RESTORE_AT || 90);
const TOTAL = Number(__ENV.TOTAL || 120);
const DEGRADATION = __ENV.DEGRADE || 'timeout';
const RESULT_FILE = `/loadtest/results/${STRATEGY}.json`;

const PHASES = ['normal', 'degraded', 'recovered'];
const JSON_HEADERS = { 'Content-Type': 'application/json' };

// All three providers equally healthy and fast, so the starting point is the same for both strategies.
const HEALTHY = { errorPercent: 0, declinePercent: 0, minLatencyMillis: 50, maxLatencyMillis: 100, mode: 'UP' };
const DEGRADED = DEGRADATION === 'errors'
  ? { ...HEALTHY, errorPercent: 60 }
  // Slower than the payment service's 2 s read timeout: every call to alpha ends as a timeout.
  : { ...HEALTHY, minLatencyMillis: 3000, maxLatencyMillis: 3000 };

const paymentOk = new Rate('payment_ok');
const wastedAttempts = new Trend('wasted_attempts');
const alphaFirst = new Rate('alpha_first');

// k6 only reports a tagged sub-metric if a threshold names it, so each phase gets a threshold that cannot fail.
const thresholds = {};
for (const phase of PHASES) {
  thresholds[`http_req_duration{phase:${phase}}`] = ['max>=0'];
  thresholds[`payment_ok{phase:${phase}}`] = ['rate>=0'];
  thresholds[`wasted_attempts{phase:${phase}}`] = ['max>=0'];
  thresholds[`alpha_first{phase:${phase}}`] = ['rate>=0'];
}

export const options = {
  scenarios: {
    payments: {
      // A fixed arrival rate: slow responses cannot slow the test down and hide their own cost.
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: `${TOTAL}s`,
      preAllocatedVUs: 60,
      maxVUs: 400,
      exec: 'pay',
    },
    degrade: { executor: 'shared-iterations', vus: 1, iterations: 1, startTime: `${DEGRADE_AT}s`, exec: 'degradeAlpha' },
    restore: { executor: 'shared-iterations', vus: 1, iterations: 1, startTime: `${RESTORE_AT}s`, exec: 'restoreAlpha' },
  },
  thresholds,
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

function configure(psp, config) {
  const response = http.put(`${PSP_URL}/admin/psps/${psp}`, JSON.stringify(config), { headers: JSON_HEADERS });
  check(response, { [`${psp} reconfigured`]: (r) => r.status === 200 });
}

export function setup() {
  for (const psp of ['alpha', 'bravo', 'charlie']) {
    configure(psp, HEALTHY);
  }
  return { run: `${Date.now()}` };
}

export function degradeAlpha() {
  configure('alpha', DEGRADED);
}

export function restoreAlpha() {
  configure('alpha', HEALTHY);
}

export function pay(data) {
  const elapsed = (Date.now() - exec.scenario.startTime) / 1000;
  const phase = elapsed < DEGRADE_AT ? 'normal' : elapsed < RESTORE_AT ? 'degraded' : 'recovered';

  const response = http.post(
    `${PAYMENT_URL}/payments`,
    JSON.stringify({ merchantId: `bench-${data.run}`, amountPaise: 10000, method: 'UPI' }),
    {
      headers: { ...JSON_HEADERS, 'Idempotency-Key': `bench-${data.run}-${exec.scenario.iterationInTest}` },
      tags: { phase },
      timeout: '30s',
    },
  );
  check(response, { 'created (HTTP 201)': (r) => r.status === 201 });

  let payment = null;
  try {
    payment = response.json();
  } catch (e) {
    payment = null;
  }
  paymentOk.add(response.status === 201 && payment !== null && payment.status === 'SUCCEEDED', { phase });
  if (payment !== null && Array.isArray(payment.attempts) && payment.attempts.length > 0) {
    wastedAttempts.add(payment.attempts.filter((a) => a.outcome === 'UNAVAILABLE').length, { phase });
    alphaFirst.add(payment.attempts[0].provider === 'alpha', { phase });
  }
}

export function teardown() {
  // The simulator's normal behaviour, whatever happened during the run.
  configure('alpha', { errorPercent: 0, declinePercent: 2, minLatencyMillis: 50, maxLatencyMillis: 150, mode: 'UP' });
  configure('bravo', { errorPercent: 0, declinePercent: 2, minLatencyMillis: 100, maxLatencyMillis: 300, mode: 'UP' });
  configure('charlie', { errorPercent: 0, declinePercent: 2, minLatencyMillis: 200, maxLatencyMillis: 500, mode: 'UP' });
}

function summarise(data, phase) {
  const metric = (name) => data.metrics[`${name}{phase:${phase}}`];
  const duration = metric('http_req_duration');
  const ok = metric('payment_ok');
  const wasted = metric('wasted_attempts');
  const alpha = metric('alpha_first');
  return {
    payments: ok ? ok.values.passes + ok.values.fails : 0,
    successRate: ok ? ok.values.rate : null,
    avgMs: duration ? duration.values.avg : null,
    p95Ms: duration ? duration.values['p(95)'] : null,
    p99Ms: duration ? duration.values['p(99)'] : null,
    wastedAttemptsPerPayment: wasted ? wasted.values.avg : null,
    alphaFirstShare: alpha ? alpha.values.rate : null,
  };
}

export function handleSummary(data) {
  const phases = {};
  for (const phase of PHASES) {
    phases[phase] = summarise(data, phase);
  }
  const result = { strategy: STRATEGY, rate: RATE, degradation: DEGRADATION, phases };

  const fmt = (value, digits) => (value === null || value === undefined ? '-' : value.toFixed(digits));
  const lines = [`\nstrategy: ${STRATEGY}   rate: ${RATE}/s   degradation: ${DEGRADATION}\n`];
  for (const phase of PHASES) {
    const p = phases[phase];
    lines.push(
      `${phase.padEnd(10)} payments ${String(p.payments).padStart(5)}  success ${fmt(p.successRate * 100, 1)}%  ` +
        `p95 ${fmt(p.p95Ms, 0)} ms  p99 ${fmt(p.p99Ms, 0)} ms  wasted/payment ${fmt(p.wastedAttemptsPerPayment, 2)}  ` +
        `alpha first ${fmt(p.alphaFirstShare * 100, 0)}%`,
    );
  }
  return { stdout: lines.join('\n') + '\n', [RESULT_FILE]: JSON.stringify(result, null, 2) };
}