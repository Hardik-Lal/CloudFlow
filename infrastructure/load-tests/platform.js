// System-level load test of the CloudFlow API (plan §11): 10, 50 and 100 virtual users, each
// reading a project dashboard (project, environment metrics, deployment history).
//   k6 run -e API=http://localhost:8081 -e TOKEN=<access token> -e PROJECT=<id> -e ENV=<id> \
//     -e VUS=10 infrastructure/load-tests/platform.js
import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || "60s",
  summaryTrendStats: ["avg", "med", "p(95)", "max"],
};

const api = `${__ENV.API || "http://localhost:8081"}/api/v1`;
const params = { headers: { Authorization: `Bearer ${__ENV.TOKEN}` } };

export default function () {
  const responses = http.batch([
    ["GET", `${api}/projects/${__ENV.PROJECT}`, null, params],
    ["GET", `${api}/environments/${__ENV.ENV}/metrics`, null, params],
    ["GET", `${api}/projects/${__ENV.PROJECT}/deployments?page=0&size=20`, null, params],
  ]);
  for (const r of responses) check(r, { "status is 200": (res) => res.status === 200 });
  sleep(1);
}
