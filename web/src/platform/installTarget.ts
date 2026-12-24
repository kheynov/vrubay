type Browser = {
  userAgent: string
  userAgentData?: { platform: string; brands?: readonly { brand: string }[] }
}

// Chromium-based browsers also claim Chrome in their user agent. Only show the
// installer when the browser explicitly identifies itself as Google Chrome.
export function isAndroidChrome({ userAgent, userAgentData }: Browser): boolean {
  return userAgentData?.platform === 'Android' &&
    userAgentData.brands?.some(({ brand }) => brand === 'Google Chrome') === true &&
    !/\b(?:YaBrowser|SamsungBrowser|EdgA|OPR)\/|;\s*wv\b/i.test(userAgent)
}
