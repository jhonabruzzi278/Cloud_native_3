import { Fragment, useState } from 'react';
import { fecha, pesos } from '../format.js';
import { useCarga } from '../useCarga.js';
import Estado from './Estado.jsx';
import Paginado from './Paginado.jsx';

function Historial({ api, eventId }) {
  const detalle = useCarga(() => api.detalleVenta(eventId), [api, eventId]);
  if (detalle.error) return <p className="error">{detalle.error}</p>;
  if (!detalle.datos) return <p>Cargando historial…</p>;
  return (
    <ol>
      {detalle.datos.historial.map((h, i) => (
        <li key={i}>{fecha(h.en)} · {h.desde ?? '—'} → <strong>{h.hacia}</strong> · {h.origen}{h.motivo ? ` · ${h.motivo}` : ''}</li>
      ))}
    </ol>
  );
}

export default function MisCompras({ api }) {
  const [pagina, setPagina] = useState(0);
  const [abierta, setAbierta] = useState('');
  const lista = useCarga(() => api.misVentas(pagina), [api, pagina]);

  return (
    <section>
      <h2>Mis compras</h2>
      <p className="nota">Todas tus ventas, en cualquier estado. <button className="secundario" onClick={lista.recargar}>Actualizar</button></p>
      {lista.cargando && !lista.datos && <p>Cargando…</p>}
      {lista.error && <p className="error" role="alert">{lista.error} <button onClick={lista.recargar}>Reintentar</button></p>}
      {lista.datos?.ventas.length === 0 && <p>Todavía no tienes compras.</p>}
      {lista.datos?.ventas.length > 0 && (
        <>
          <table>
            <thead><tr><th>Fecha</th><th>Tienda</th><th>Producto</th><th>Cant.</th><th>Total</th><th>Estado</th><th></th></tr></thead>
            <tbody>
              {lista.datos.ventas.map((v) => (
                <Fragment key={v.eventId}>
                  <tr>
                    <td>{fecha(v.creadaEn)}</td>
                    <td>{v.tienda}</td>
                    <td>{v.producto}</td>
                    <td>{v.cantidad}</td>
                    <td>{pesos(v.totalClp)}</td>
                    <td><Estado estado={v.estado} texto={v.estadoTexto} motivo={v.motivoTexto} /></td>
                    <td>
                      <button className="secundario" aria-expanded={abierta === v.eventId} onClick={() => setAbierta(abierta === v.eventId ? '' : v.eventId)}>
                        Historial
                      </button>
                    </td>
                  </tr>
                  {abierta === v.eventId && (
                    <tr><td colSpan="7"><code>{v.eventId}</code><Historial api={api} eventId={v.eventId} /></td></tr>
                  )}
                </Fragment>
              ))}
            </tbody>
          </table>
          <Paginado {...lista.datos} cambiar={setPagina} />
        </>
      )}
    </section>
  );
}
