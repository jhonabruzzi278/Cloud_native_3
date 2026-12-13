import { InteractionRequiredAuthError } from '@azure/msal-browser';
import { describe, expect, it, vi } from 'vitest';
import { crearAuthEntra } from '../src/auth/entra.js';
import { msalConfig, scopesApi } from '../src/auth/msalConfig.js';
import { decodificarClaims } from '../src/claims.js';
import { leerConfig } from '../src/config.js';

const CONFIG = { tenantId: 'tenant', clientId: 'spa', apiClientId: 'api' };

function msalFalso({ silencioso } = {}) {
  const cuenta = { name: 'Persona', username: 'p@example.com' };
  const llamadas = {};
  class Cliente {
    constructor(config) { llamadas.config = config; }
    initialize = async () => {};
    handleRedirectPromise = async () => ({ account: cuenta });
    getActiveAccount = () => cuenta;
    getAllAccounts = () => [cuenta];
    setActiveAccount = () => {};
    loginRedirect = vi.fn(async (p) => { llamadas.login = p; });
    logoutRedirect = vi.fn();
    acquireTokenRedirect = vi.fn(async (p) => { llamadas.redirect = p; });
    acquireTokenSilent = silencioso ?? (async () => ({ accessToken: 'ACCESS', idToken: 'ID' }));
  }
  return { Cliente, llamadas };
}

describe('Entra ID', () => {
  it('usa el tenant propio, el redirect puente y sessionStorage, sin secreto', () => {
    const config = msalConfig(CONFIG, 'http://localhost:5173');
    expect(config.auth.authority).toBe('https://login.microsoftonline.com/tenant');
    expect(config.auth.redirectUri).toBe('http://localhost:5173/redirect.html');
    expect(config.cache.cacheLocation).toBe('sessionStorage');
    expect(JSON.stringify(config)).not.toMatch(/secret/i);
  });

  it('pide los scopes de la API propia', () => {
    expect(scopesApi('api')).toEqual(['api://api/ventas.crear', 'api://api/ventas.leer']);
  });

  it('FE-02: entrega el access token, nunca el ID token', async () => {
    const { Cliente, llamadas } = msalFalso();
    const auth = await crearAuthEntra(CONFIG, { Cliente, origin: 'http://x' });
    expect(await auth.getToken()).toBe('ACCESS');
    await auth.login();
    expect(llamadas.login.scopes).toEqual(scopesApi('api'));
  });

  it('FE-05: si hace falta interacción, redirige a iniciar sesión', async () => {
    const { Cliente, llamadas } = msalFalso({ silencioso: async () => { throw new InteractionRequiredAuthError('interaction_required'); } });
    const auth = await crearAuthEntra(CONFIG, { Cliente, origin: 'http://x' });
    expect(await auth.getToken()).toBeNull();
    expect(llamadas.redirect.scopes).toEqual(scopesApi('api'));
  });
});

describe('configuración y claims', () => {
  it('dice qué falta según el modo', () => {
    expect(leerConfig({}).faltan).toEqual(['apiBase', 'tenantId', 'clientId', 'apiClientId']);
    expect(leerConfig({ authMode: 'dev', apiBase: 'http://a/', devTokenUrl: 'http://t' })).toMatchObject({ faltan: [], apiBase: 'http://a' });
  });

  it('decodifica el payload en UTF-8 para mostrarlo', () => {
    const payload = Buffer.from(JSON.stringify({ name: 'Muñoz', scp: 'ventas.leer' })).toString('base64url');
    expect(decodificarClaims(`x.${payload}.y`)).toEqual({ name: 'Muñoz', scp: 'ventas.leer' });
  });
});
