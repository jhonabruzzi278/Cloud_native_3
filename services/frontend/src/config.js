export function leerConfig(crudo = globalThis.__CONFIG__ ?? {}) {
  const authMode = crudo.authMode === 'dev' ? 'dev' : 'entra';
  const requeridos = authMode === 'dev' ? ['apiBase', 'devTokenUrl'] : ['apiBase', 'tenantId', 'clientId', 'apiClientId'];
  return {
    ...crudo,
    authMode,
    apiBase: (crudo.apiBase ?? '').replace(/\/+$/, ''),
    faltan: requeridos.filter((clave) => !crudo[clave]),
  };
}
