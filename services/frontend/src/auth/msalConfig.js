export const SCOPES = ['ventas.crear', 'ventas.leer'];

/** Scopes de la API (no de Graph): con ellos el access token sale con aud = API y claim scp. */
export const scopesApi = (apiClientId) => SCOPES.map((scope) => `api://${apiClientId}/${scope}`);

export function msalConfig({ tenantId, clientId }, origin) {
  return {
    auth: {
      clientId,
      authority: `https://login.microsoftonline.com/${tenantId}`,
      redirectUri: `${origin}/redirect.html`,
      postLogoutRedirectUri: `${origin}/`,
    },
    cache: { cacheLocation: 'sessionStorage' },
  };
}
