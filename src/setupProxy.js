// Forward SSO/API calls to the Express SP on :4000.
// (CRA's "proxy" field skips browser navigations (Accept: text/html) and can crash
// on machines without a LAN IP, so the proxy is configured explicitly here.)
const { createProxyMiddleware } = require('http-proxy-middleware');

module.exports = function setupProxy(app) {
  app.use(
    createProxyMiddleware(['/api', '/saml'], {
      target: process.env.SSO_SERVER_URL || 'http://localhost:4000',
    })
  );
};
