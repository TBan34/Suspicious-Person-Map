import React, { useEffect, useState } from 'react';
import { getReports } from './services/api';
import AddressList from './components/AddressList';
import MapView from './components/MapView';
import ReportDetail from './components/ReportDetail';
import './App.css';
import logo from './assets/SuspiciousPersonMapLogo.png';

function App() {
  const [reports, setReports] = useState([]);
  const [selection, setSelection] = useState(null);
  const [loading, setLoading] = useState(true);
  const selectedReport = selection?.report ?? null;

  useEffect(() => {
    const fetchReports = async () => {
      try {
        const data = await getReports();
        setReports(data);
      } catch {
        console.error('Failed to fetch reports');
      } finally {
        setLoading(false);
      }
    };

    fetchReports();
  }, []);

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
          {loading ? (
            <div className="loading">読み込み中...</div>
          ) : (
            <MapView
              reports={reports}
              onMarkerClick={handleMarkerClick}
              selection={selection}
            />
          )}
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
