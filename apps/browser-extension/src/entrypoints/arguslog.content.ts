import browser from 'webextension-polyfill';

import { LOCAL_DASHBOARD_MATCH } from '../shared/constants/local-addresses';
import { parseArgusContext } from '../shared/utils/parse-page-context';

export default defineContentScript({
  matches: [LOCAL_DASHBOARD_MATCH],
  runAt: 'document_idle',
  main() {
    const context = parseArgusContext(new URL(window.location.href));
    if (!context) {
      return;
    }

    browser.runtime.sendMessage({
      type: 'page-context/publish',
      payload: context,
    });
  },
});
