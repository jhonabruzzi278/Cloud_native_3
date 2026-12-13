export const INTERVALO_MS = 3000;
export const debeSeguir = (orden) => orden?.estado === 'PENDING';

/** Consulta la orden cada 3 s mientras siga PENDING. Devuelve la función que detiene el seguimiento. */
export function seguirOrden({ api, ordenId, alActualizar, alFallar, intervalo = INTERVALO_MS }) {
  let temporizador;
  let detenido = false;
  async function consultar() {
    let seguir = true;
    try {
      const orden = await api.orden(ordenId);
      if (detenido) return;
      alActualizar(orden);
      seguir = debeSeguir(orden);
    } catch (e) {
      if (detenido) return;
      alFallar(e);
      seguir = e.status !== 401 && e.status !== 404;
    }
    if (seguir) temporizador = setTimeout(consultar, intervalo);
  }
  temporizador = setTimeout(consultar, intervalo);
  return () => {
    detenido = true;
    clearTimeout(temporizador);
  };
}
