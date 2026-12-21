import React, { useEffect, useState } from 'react';
import { getReports } from './services/api';
import AddressList from './components/AddressList';
import MapView from './components/MapView';
import ReportDetail from './components/ReportDetail';
import './App.css';
import logo from './assets/SuspiciousPersonMapLogo.png';

function App() {
  const [reportState, setReportState] = useState({ status: 'loading' });
  const [selection, setSelection] = useState(null);
  const selectedReport = selection?.report ?? null;

  useEffect(() => {
    const controller = new AbortController();

    const fetchReports = async () => {
      try {
        const reports = await getReports(controller.signal);
        setReportState({ status: 'ready', reports });
      } catch {
        // 画面の破棄や StrictMode の再実行による中断は取得失敗に含めない。
        if (!controller.signal.aborted) {
          setReportState({ status: 'maintenance' });
        }
      }
    };

    fetchReports();
    return () => controller.abort();
  }, []);

  if (reportState.status === 'loading') {
    return (
      <div className="loading" role="status">
        読み込み中...
      </div>
    );
  }

  if (reportState.status === 'maintenance') {
    // ページ更新時に再び取得を試せるよう、元の URL のまま案内を表示する。
    return (
      <iframe
        className="maintenance-page"
        src="/maintenance.html"
        title="不審者マップのメンテナンスのお知らせ"
      />
    );
  }

  const { reports } = reportState;

  const handleReportSelect = (report) => {
    // 地図を動かした後に同じ行を選び直しても、ピンの位置へ戻れるようにする。
    setSelection({ report, fromListFlg: true });
  };

  const handleMarkerClick = (report) => {
    setSelection({ report, fromListFlg: false });
  };

  return (
    <div className="app">
      <header className="app-header">
        <h1>
          <img src={logo} alt="福岡市不審者マップ" className="header-logo" />
        </h1>
      </header>

      <main className="app-main">
        <aside className="sidebar-left">
          <AddressList
            reports={reports}
            onSelect={handleReportSelect}
            selectedReport={selectedReport}
          />
        </aside>

        <section className="map-section">
          <MapView
            reports={reports}
            onMarkerClick={handleMarkerClick}
            selection={selection}
          />
        </section>

        <aside className="sidebar-right">
          <ReportDetail report={selectedReport} />
        </aside>
      </main>

      <footer className="app-footer">
        <h2>©TBan34</h2>
      </footer>
    </div>
  );
}

export default App;
