import React, { useMemo, useState } from 'react';
import './AddressList.css';

function AddressList({ reports, onSelect, selectedReport }) {
  // アコーディオン: 開いているグループの index（null はすべて閉じる）
  const [openIndex, setOpenIndex] = useState(0);

  // 都道府県+市区町村でグループ化
  const groupedReports = useMemo(() => {
    const groups = {};
    reports.forEach((report) => {
      const prefecture = report.prefecture || '未設定';
      const municipality = report.municipality || '未設定';
      const key = `${prefecture}${municipality}`;
      
      if (!groups[key]) {
        groups[key] = {
          prefecture,
          municipality,
          reports: [],
        };
      }
      groups[key].reports.push(report);
    });
    return Object.values(groups);
  }, [reports]);

  return (
    <div className="address-list">
      <h2 className="address-list-title">情報一覧</h2>

      {groupedReports.length === 0 ? (
        <div className="address-list-empty">データがありません</div>
      ) : (
        <div className="address-list-content">
          {groupedReports.map((group, index) => {
            const isOpen = openIndex === index;
            return (
              <div key={index} className="address-group">
                <button
                  type="button"
                  className={`address-group-header ${isOpen ? 'is-open' : ''}`}
                  onClick={() => setOpenIndex(isOpen ? null : index)}
                  aria-expanded={isOpen}
                  aria-controls={`address-group-body-${index}`}
                  id={`address-group-heading-${index}`}
                >
                  <span>
                    {group.prefecture}
                    {group.municipality}({group.reports.length})
                  </span>
                  <span className="address-group-header-icon" aria-hidden>
                    {isOpen ? '▼' : '▶'}
                  </span>
                </button>
                <div
                  id={`address-group-body-${index}`}
                  role="region"
                  aria-labelledby={`address-group-heading-${index}`}
                  className={`address-group-body ${isOpen ? 'is-open' : ''}`}
                >
                  <div className="address-group-items">
                    {group.reports.map((report) => {
                      const address =
                        [
                          report.prefecture,
                          report.municipality,
                          report.townArea,
                          report.blockAndHouseNumber,
                        ]
                          .filter(Boolean)
                          .join(' ') || '住所未設定';
                      const isSelected = selectedReport?.id === report.id;

                      return (
                        <div
                          key={report.id}
                          className={`address-item ${isSelected ? 'selected' : ''}`}
                          onClick={() => onSelect(report)}
                        >
                          <div className="address-item-text">{address}</div>
                          {report.description && (
                            <div className="address-item-description">
                              {report.description.length > 30
                                ? `${report.description.substring(0, 30)}...`
                                : report.description}
                            </div>
                          )}
                        </div>
                      );
                    })}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}

export default AddressList;
