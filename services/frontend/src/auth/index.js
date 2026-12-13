export async function crearAuth(config) {
  if (config.authMode === 'dev') {
    if (__DEV_AUTH__) {
      const { crearAuthDev } = await import('./dev.js');
      return crearAuthDev(config);
    }
    throw new Error('Esta compilación no incluye el modo de desarrollo (AUTH_MODE=dev).');
  }
  const { crearAuthEntra } = await import('./entra.js');
  return crearAuthEntra(config);
}
