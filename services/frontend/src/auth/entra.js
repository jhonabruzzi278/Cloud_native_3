// Authorization Code + PKCE: MSAL genera code_verifier/code_challenge (S256). No hay secreto ni flujo implícito.
import { InteractionRequiredAuthError, PublicClientApplication } from '@azure/msal-browser';
import { msalConfig, scopesApi } from './msalConfig.js';

export async function crearAuthEntra(config, { Cliente = PublicClientApplication, origin = window.location.origin } = {}) {
  const pca = new Cliente(msalConfig(config, origin));
  await pca.initialize();
  const retorno = await pca.handleRedirectPromise();
  const cuenta = retorno?.account ?? pca.getActiveAccount() ?? pca.getAllAccounts()[0] ?? null;
  if (cuenta) pca.setActiveAccount(cuenta);

  const scopes = scopesApi(config.apiClientId);
  const reautenticar = () => pca.acquireTokenRedirect({ scopes, account: pca.getActiveAccount() ?? undefined });

  return {
    modo: 'entra',
    usuario() {
      const activa = pca.getActiveAccount();
      return activa ? { nombre: activa.name || activa.username } : null;
    },
    login: () => pca.loginRedirect({ scopes }),
    logout: () => pca.logoutRedirect({ account: pca.getActiveAccount() }),
    reautenticar,
    /** Siempre el ACCESS token; el ID token solo sirve para que la SPA sepa quién entró. */
    async getToken({ forzar = false } = {}) {
      const account = pca.getActiveAccount();
      if (!account) return null;
      try {
        const resultado = await pca.acquireTokenSilent({ scopes, account, forceRefresh: forzar });
        return resultado.accessToken;
      } catch (error) {
        if (error instanceof InteractionRequiredAuthError) {
          await reautenticar();
          return null;
        }
        throw error;
      }
    },
  };
}
