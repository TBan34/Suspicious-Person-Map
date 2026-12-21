import React, { useCallback, useEffect, useMemo } from 'react';
import { GoogleMap, Marker, useGoogleMap, useLoadScript } from '@react-google-maps/api';
import './MapView.css';

// 福岡県福岡市の座標（デフォルト表示）
const DEFAULT_CENTER = {
  lat: 33.5904,
  lng: 130.4017,
};

const DEFAULT_ZOOM = 13;

// 赤色のピンアイコンのURL（Google Mapsのデフォルト赤ピン）
const RED_MARKER_ICON = {
  url: 'https://maps.google.com/mapfiles/ms/icons/red-dot.png',
  scaledSize: { width: 32, height: 32 },
};

const mapContainerStyle = {
  width: '100%',
  height: '100%',
};

function getReportPosition(report) {
  if (report.latitude == null || report.longitude == null) return null;

  return { lat: Number(report.latitude), lng: Number(report.longitude) };
}

// 地図の読み込み中に一覧で選択した場合も、地図が使えるようになってから移動する。
function PanToSelection({ selection }) {
  const map = useGoogleMap();

  useEffect(() => {
    if (!selection?.fromListFlg) return;

    const position = getReportPosition(selection.report);
    if (position) map.panTo(position);
  }, [map, selection]);

  return null;
}

function MapView({ reports, onMarkerClick, selection }) {
  const { isLoaded, loadError } = useLoadScript({
    googleMapsApiKey: import.meta.env.VITE_GOOGLE_MAPS_API_KEY || '',
  });

  const mapOptions = useMemo(
    () => ({
      disableDefaultUI: false,
      zoomControl: true,
      streetViewControl: false,
      mapTypeControl: true,
      fullscreenControl: true,
      styles: [
        {
          featureType: 'all',
          elementType: 'geometry',
          stylers: [{ color: '#242424' }],
        },
        {
          featureType: 'all',
          elementType: 'labels.text.stroke',
          stylers: [{ color: '#0b0b0b' }, { weight: 3 }],
        },
        {
          featureType: 'all',
          elementType: 'labels.text.fill',
          stylers: [{ color: '#e0e0e0' }],
        },
        {
          featureType: 'water',
          elementType: 'geometry',
          stylers: [{ color: '#1a1a1a' }],
        },
        {
          featureType: 'road',
          elementType: 'geometry',
          stylers: [{ color: '#2d2d2d' }],
        },
      ],
    }),
    []
  );

  const handleMarkerClick = useCallback(
    (report) => {
      if (onMarkerClick) {
        onMarkerClick(report);
      }
    },
    [onMarkerClick]
  );

  if (loadError) {
    return (
      <div className="map-error">
        <p>地図の読み込みに失敗しました</p>
        <p className="map-error-detail">
          Google Maps APIキーを設定してください
        </p>
      </div>
    );
  }

  if (!isLoaded) {
    return (
      <div className="map-loading">
        <div className="map-loading-spinner"></div>
        <p>地図を読み込み中...</p>
      </div>
    );
  }

  return (
    <div className="map-view">
      <GoogleMap
        mapContainerStyle={mapContainerStyle}
        center={DEFAULT_CENTER}
        zoom={DEFAULT_ZOOM}
        options={mapOptions}
      >
        <PanToSelection selection={selection} />
        {reports &&
          reports.map((report) => {
            const position = getReportPosition(report);
            if (!position) return null;

            const selectedFlg = selection?.report.id === report.id;

            return (
              <Marker
                key={report.id}
                position={position}
                icon={RED_MARKER_ICON}
                onClick={() => handleMarkerClick(report)}
                title={
                  report.description
                    ? `${report.prefecture || ''}${report.municipality || ''} - ${report.description}`
                    : `${report.prefecture || ''}${report.municipality || ''}`
                }
                animation={selectedFlg ? window.google?.maps?.Animation?.BOUNCE : null}
              />
            );
          })}
      </GoogleMap>

      <div className="map-info">
        <p className="map-info-item">ピンを選択することで不審者情報の詳細が確認できます</p>
      </div>
    </div>
  );
}

export default MapView;
