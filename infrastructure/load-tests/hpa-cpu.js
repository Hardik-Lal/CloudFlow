// CPU load for the autoscaling demo. The demo app's /work?ms=N endpoint burns CPU for N ms.
//   k6 run -e TARGET=http://localhost:30029 infrastructure/load-tests/hpa-cpu.js
// Watch replicas meanwhile: docker exec cloudflow-k3s-1 kubectl get hpa -A -w
import http from "k6/http";
import { check } from "k6";

export const options = {
  scenarios: {
    cpu: {
      executor: "constant-vus",
      vus: Number(__ENV.VUS || 8),
      duration: __ENV.DURATION || "3m",
    },
  },
};

const target = __ENV.TARGET || "http://localhost:30029";
const work = __ENV.WORK_MS || "200";

export default function () {
  const res = http.get(`${target}/work?ms=${work}`);
  check(res, { "status is 200": (r) => r.status === 200 });
}
