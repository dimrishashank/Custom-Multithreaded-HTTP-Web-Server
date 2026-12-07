const out = document.getElementById("outputConsole");

async function loadMetrics() {
  try {
    const res = await fetch("/api/metrics");
    const data = await res.json();
    document.getElementById("mMode").textContent = data.mode;
    document.getElementById("mReq").textContent = data.totalRequests;
    document.getElementById("mActive").textContent = data.activeConnections;
    document.getElementById("mPeak").textContent = data.peakActiveConnections;
    document.getElementById("mLat").textContent = data.latencyMs.avg;
    document.getElementById("mCache").textContent = `${data.cache.hits} / ${data.cache.misses}`;
  } catch (err) {
    out.textContent = "Failed to fetch metrics: " + err;
  }
}

document.getElementById("refreshBtn").addEventListener("click", loadMetrics);

document.getElementById("testInfoBtn").addEventListener("click", async () => {
  const ver = document.getElementById("apiVersion").value;
  const res = await fetch("/api/info", {
    headers: { "X-API-Version": ver }
  });
  const rule = res.headers.get("X-Route-Rule");
  const body = await res.json();
  out.textContent = `GET /api/info (X-API-Version: ${ver})\nMatched Rule: ${rule}\n\n` + JSON.stringify(body, null, 2);
  loadMetrics();
});

document.getElementById("testPostBtn").addEventListener("click", async () => {
  const payload = document.getElementById("echoInput").value;
  const res = await fetch("/api/echo", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: payload
  });
  const body = await res.json();
  out.textContent = `POST /api/echo (${res.status})\n\n` + JSON.stringify(body, null, 2);
  loadMetrics();
});

loadMetrics();
