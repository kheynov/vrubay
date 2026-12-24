export function notifyPlaying(title: string) {
  if (window.isSecureContext && document.hidden && 'Notification' in window && Notification.permission === 'granted'
      && 'serviceWorker' in navigator) {
    void navigator.serviceWorker.getRegistration().then(registration =>
      registration?.showNotification('Играет твой клип', {
        body: title, icon: '/icon-192.png', tag: 'playing',
      })).catch(() => {})
  }
}
