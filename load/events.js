// Sends events at a steady rate. An event that was not accepted is sent again with the same key until it is, as a company
// should do it.
import http from "k6/http";
import { sleep } from "k6";
import { Counter } from "k6/metrics";

const accepted = new Counter("accepted");
const again = new Counter("sent_again");

export const options = {
  scenarios: {
    events: {
      executor: "constant-arrival-rate",
      rate: Number(__ENV.RATE || 100),
      timeUnit: "1s",
      duration: __ENV.DURATION || "20s",
      preAllocatedVUs: 200,
      maxVUs: 2000,
      gracefulStop: "90s",
    },
  },
};

export default function () {
  const key = `${__ENV.RUN}-${__VU}-${__ITER}`;
  const body = JSON.stringify({ type: __ENV.TYPE, data: { key } });
  const params = {
    headers: { Authorization: `Bearer ${__ENV.KEY}`, "Content-Type": "application/json", "Idempotency-Key": key },
    timeout: "10s",
  };
  while (http.post(`${__ENV.API}/v1/messages`, body, params).status !== 202) {
    again.add(1);
    sleep(0.5);
  }
  accepted.add(1);
}

export function handleSummary(data) {
  const count = (name) => (data.metrics[name] ? data.metrics[name].values.count : 0);
  return { stdout: `accepted=${count("accepted")} again=${count("sent_again")} dropped=${count("dropped_iterations")}\n` };
}
