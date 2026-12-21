const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL ?? ''
).replace(/\/+$/, '');

if (API_BASE_URL === undefined) {
  throw new Error('VITE_API_BASE_URL is not configured');
}

// メンテナンス画面へ切り替えるまでの不審者情報の取得待ち時間（ミリ秒）。
const REPORTS_TIMEOUT_MS = 5000;

// 不審者情報を全件取得する。
export async function getReports(signal) {
  const timeoutSignal = AbortSignal.timeout(REPORTS_TIMEOUT_MS);
  const response = await fetch(`${API_BASE_URL}/api/reports`, {
    cache: 'no-store',
    signal: signal ? AbortSignal.any([signal, timeoutSignal]) : timeoutSignal,
  });
  if (!response.ok) {
    throw new Error('Failed to fetch reports');
  }
  return await response.json();
}

// 不審者情報を追加する場合の処理（将来用）。
export async function addReport(data) {
  const response = await fetch(`${API_BASE_URL}/api/reports`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(data),
  });
  if (!response.ok) {
    throw new Error('Failed to add report');
  }
  return await response.json();
}
