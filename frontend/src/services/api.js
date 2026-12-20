const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL ?? ''
).replace(/\/+$/, '');

if (API_BASE_URL === undefined) {
  throw new Error('VITE_API_BASE_URL is not configured');
}

// 不審者情報を全件取得する。
export async function getReports() {
  const response = await fetch(`${API_BASE_URL}/api/reports`);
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
