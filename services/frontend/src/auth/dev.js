// MODO DESARROLLO (marca: idp-dev-local). Pide tokens con forma de Entra v2 a services/scripts/idp-dev.mjs para probar
// la SPA sin tenant. No entra al bundle de producción y el BFF de AWS no acepta estos tokens.
import { decodificarClaims } from '../claims.js';

const CLAVE = 'idp-dev-local';

export function crearAuthDev(config, { fetchFn = (...a) => fetch(...a), almacen = sessionStorage, recargar = () => window.location.assign('/') } = {}) {
  const leer = () => JSON.parse(almacen.getItem(CLAVE) ?? 'null');

  async function pedir(usuario) {
    const respuesta = await fetchFn(config.devTokenUrl, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ usuario }),
    });
    if (!respuesta.ok) throw new Error(`El proveedor de desarrollo respondió ${respuesta.status}`);
    const { accessToken } = await respuesta.json();
    almacen.setItem(CLAVE, JSON.stringify({ usuario, accessToken }));
    return accessToken;
  }

  const salir = async () => {
    almacen.clear();
    recargar();
  };

  return {
    modo: 'dev',
    usuario() {
      const sesion = leer();
      return sesion ? { nombre: decodificarClaims(sesion.accessToken).name } : null;
    },
    async login(usuario = 'a') {
      await pedir(usuario);
      recargar();
    },
    logout: salir,
    reautenticar: salir,
    async getToken({ forzar = false } = {}) {
      const sesion = leer();
      if (!sesion) return null;
      const vencido = decodificarClaims(sesion.accessToken).exp * 1000 < Date.now() + 30_000;
      return forzar || vencido ? pedir(sesion.usuario) : sesion.accessToken;
    },
  };
}
