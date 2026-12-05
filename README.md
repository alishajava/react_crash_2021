# Getting Started with Create React App

This project was bootstrapped with [Create React App](https://github.com/facebook/create-react-app).

## Available Scripts

In the project directory, you can run:

### `npm start`

Runs the app in the development mode.\
Open [http://localhost:3000](http://localhost:3000) to view it in your browser.

The page will reload when you make changes.\
You may also see any lint errors in the console.

### `npm test`

Launches the test runner in the interactive watch mode.\
See the section about [running tests](https://facebook.github.io/create-react-app/docs/running-tests) for more information.

### `npm run build`

Builds the app for production to the `build` folder.\
It correctly bundles React in production mode and optimizes the build for the best performance.

The build is minified and the filenames include the hashes.\
Your app is ready to be deployed!

See the section about [deployment](https://facebook.github.io/create-react-app/docs/deployment) for more information.

### `npm run eject`

**Note: this is a one-way operation. Once you `eject`, you can't go back!**

If you aren't satisfied with the build tool and configuration choices, you can `eject` at any time. This command will remove the single build dependency from your project.

Instead, it will copy all the configuration files and the transitive dependencies (webpack, Babel, ESLint, etc) right into your project so you have full control over them. All of the commands except `eject` will still work, but they will point to the copied scripts so you can tweak them. At this point you're on your own.

You don't have to ever use `eject`. The curated feature set is suitable for small and middle deployments, and you shouldn't feel obligated to use this feature. However we understand that this tool wouldn't be useful if you couldn't customize it when you are ready for it.

## Learn More

You can learn more in the [Create React App documentation](https://facebook.github.io/create-react-app/docs/getting-started).

To learn React, check out the [React documentation](https://reactjs.org/).

### Code Splitting

This section has moved here: [https://facebook.github.io/create-react-app/docs/code-splitting](https://facebook.github.io/create-react-app/docs/code-splitting)

### Analyzing the Bundle Size

This section has moved here: [https://facebook.github.io/create-react-app/docs/analyzing-the-bundle-size](https://facebook.github.io/create-react-app/docs/analyzing-the-bundle-size)

### Making a Progressive Web App

This section has moved here: [https://facebook.github.io/create-react-app/docs/making-a-progressive-web-app](https://facebook.github.io/create-react-app/docs/making-a-progressive-web-app)

### Advanced Configuration

This section has moved here: [https://facebook.github.io/create-react-app/docs/advanced-configuration](https://facebook.github.io/create-react-app/docs/advanced-configuration)

### Deployment

This section has moved here: [https://facebook.github.io/create-react-app/docs/deployment](https://facebook.github.io/create-react-app/docs/deployment)

### `npm run build` fails to minify

This section has moved here: [https://facebook.github.io/create-react-app/docs/troubleshooting#npm-run-build-fails-to-minify](https://facebook.github.io/create-react-app/docs/troubleshooting#npm-run-build-fails-to-minify)

## SAML SSO

SAML needs a server-side Service Provider, so `server/` contains a small Express app
(`@node-saml/passport-saml`). The CRA dev server forwards `/api` and `/saml` to it via `src/setupProxy.js` (override the target with `SSO_SERVER_URL`).

1. `cd server && npm install && cp .env.example .env` and fill in the IdP values
   (export them, e.g. `set -a; . ./.env; set +a`).
2. `npm start` (port 4000), then `npm start` in the repo root (port 3000).
3. Register the SP with your IdP using `http://localhost:3000/saml/metadata`
   (ACS URL: `http://localhost:3000/saml/acs`, Entity ID = `SAML_ISSUER`).

Endpoints: `GET /saml/login`, `POST /saml/acs`, `GET /saml/metadata`, `GET /api/me`, `POST /api/logout`.
In production serve both behind one origin over HTTPS (cookie is `secure` when `NODE_ENV=production`).

### HR information (NAC)

After SAML login the server builds `employeeId`, `department`, `title`, `manager`, `groups`
(returned by `/api/me`) from SAML attributes (`SAML_ATTR_MAP`) and, if `NAC_API_URL` is set, from
the NAC REST API (NAC values win). Mapping of the NAC JSON response is set with `NAC_FIELD_MAP` /
`NAC_RESPONSE_ROOT`. If the NAC call fails, login still succeeds with SAML attributes only
(a warning is logged). See `server/.env.example`.

#### Cisco ISE

Set `NAC_PRESET=cisco-ise` (see `server/.env.example`). It calls
`GET {NAC_BASE_URL}/ers/config/internaluser/name/{user}` and reads `InternalUser`.

On ISE: Administration → System → Settings → API Settings → enable **ERS (Read)**; create an admin
in the *ERS Operator* group for `NAC_API_USER`; add the HR values as custom user attributes
(Administration → Identity Management → Settings → User Custom Attributes: `employeeId`,
`department`, `title`, `manager`). ERS returns identity groups as GUIDs, so map them to names with `NAC_GROUP_MAP`.
Limits: ERS only covers ISE *internal* users, not AD/LDAP users — if your users live in AD, put the HR
fields in the SAML assertion instead (`SAML_ATTR_MAP`).

### Using SSO from Vue, JSP and Nexacro

See [`clients/README.md`](clients/README.md): Vue 3 helpers (`clients/vue`), a Java `SsoFilter` for JSP/Servlet
(`clients/jsp`) and the Nexacro integration (`clients/nexacro`). The server needs `ALLOWED_RETURN_ORIGINS`
(and `SSO_CLIENT_SECRET` for JSP/Nexacro); see `server/.env.example`.
