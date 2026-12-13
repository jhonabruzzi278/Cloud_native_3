// Única puerta de salida de la SPA: API Gateway (en local, el BFF). Nunca llama al CRUD, a Kafka ni a la BD.
export class ErrorApi extends Error {
  constructor(status, mensaje) {
    super(mensaje);
    this.status = status;
  }
}

export function consultaPanel({ pagina = 0, tamano = 20, tienda = '', desde = '', hasta = '' } = {}) {
  const parametros = new URLSearchParams({ pagina: String(pagina), tamano: String(tamano) });
  if (tienda) parametros.set('tienda', tienda);
  if (desde) parametros.set('desde', new Date(`${desde}T00:00:00`).toISOString());
  if (hasta) {
    // "hasta" es exclusivo en la API: para incluir el día elegido se pide el comienzo del día siguiente.
    const fin = new Date(`${hasta}T00:00:00`);
    fin.setDate(fin.getDate() + 1);
    parametros.set('hasta', fin.toISOString());
  }
  return parametros.toString();
}

export function crearApi({ apiBase, auth, fetchFn = (...a) => fetch(...a) }) {
  async function llamar(ruta, { method = 'GET', body, headers = {} } = {}, reintentado = false) {
    const token = await auth.getToken({ forzar: reintentado });
    if (!token) throw new ErrorApi(401, 'Tu sesión expiró. Vuelve a iniciar sesión.');

    let respuesta;
    try {
      respuesta = await fetchFn(`${apiBase}${ruta}`, {
        method,
        headers: { Authorization: `Bearer ${token}`, ...(body ? { 'Content-Type': 'application/json' } : {}), ...headers },
        body: body ? JSON.stringify(body) : undefined,
      });
    } catch {
      throw new ErrorApi(0, 'No se pudo contactar la API. Revisa la conexión e intenta de nuevo.');
    }

    if (respuesta.status === 401) {
      // Un 401 significa que nada se procesó: se puede repetir una vez con un token renovado.
      if (!reintentado) return llamar(ruta, { method, body, headers }, true);
      await auth.reautenticar();
      throw new ErrorApi(401, 'La API rechazó el token. Vuelve a iniciar sesión.');
    }
    if (!respuesta.ok) {
      const problema = await respuesta.json().catch(() => null);
      const porDefecto = respuesta.status === 403 ? 'Tu usuario no tiene permiso para esta operación.' : `Error ${respuesta.status}`;
      throw new ErrorApi(respuesta.status, problema?.detail || porDefecto);
    }
    return respuesta.json();
  }

  return {
    catalogo: () => llamar('/bff/catalogo'),
    checkout: (pedido, clave) => llamar('/bff/checkout', { method: 'POST', body: pedido, headers: { 'Idempotency-Key': clave } }),
    orden: (ordenId) => llamar(`/bff/ordenes/${encodeURIComponent(ordenId)}`),
    misVentas: (pagina = 0) => llamar(`/bff/mis-ventas?pagina=${pagina}&tamano=20`),
    detalleVenta: (eventId) => llamar(`/bff/mis-ventas/${encodeURIComponent(eventId)}`),
    panel: (filtros) => llamar(`/bff/panel/ventas?${consultaPanel(filtros)}`),
  };
}
