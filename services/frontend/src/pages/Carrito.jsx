import { useEffect, useRef, useState } from 'react';
import { MAX_CANTIDAD, aPedido, agregar, cambiarCantidad, intentoPara, quitar, total } from '../cart.js';
import { pesos } from '../format.js';
import { debeSeguir, seguirOrden } from '../seguimiento.js';
import { useCarga } from '../useCarga.js';
import Estado from './Estado.jsx';

function Seguimiento({ api, inicial }) {
  const [orden, setOrden] = useState(inicial);
  const [error, setError] = useState('');
  useEffect(() => {
    setOrden(inicial);
    if (!debeSeguir(inicial)) return undefined;
    return seguirOrden({
      api,
      ordenId: inicial.ordenId,
      alActualizar: (nueva) => { setOrden(nueva); setError(''); },
      alFallar: (e) => setError(e.message),
    });
  }, [api, inicial]);

  return (
    <section className="tarjeta" aria-live="polite">
      <h2>Compra registrada</h2>
      <p>
        <Estado estado={orden.estado} texto={orden.estadoTexto} /> · {orden.tienda} · {pesos(orden.totalClp)}
        {orden.repetida && ' · ya estaba registrada'}
      </p>
      <table>
        <thead><tr><th>Producto</th><th>Cant.</th><th>Total</th><th>Estado</th><th>Id de la venta</th></tr></thead>
        <tbody>
          {orden.lineas.map((l) => (
            <tr key={l.eventId}>
              <td>{l.producto}</td>
              <td>{l.cantidad}</td>
              <td>{pesos(l.totalClp)}</td>
              <td><Estado estado={l.estado} texto={l.estadoTexto} motivo={l.motivoTexto} /></td>
              <td><code>{l.eventId}</code></td>
            </tr>
          ))}
        </tbody>
      </table>
      {debeSeguir(orden) && <p className="nota">Actualizando cada 3 segundos…</p>}
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}

export default function Carrito({ api, lineas, setLineas }) {
  const catalogo = useCarga(() => api.catalogo(), [api]);
  const [tiendaId, setTienda] = useState('');
  const [medioPago, setMedioPago] = useState('débito');
  const [enviando, setEnviando] = useState(false);
  const [error, setError] = useState('');
  const [orden, setOrden] = useState(null);
  const intento = useRef(JSON.parse(sessionStorage.getItem('intento') ?? 'null'));

  const tienda = tiendaId || catalogo.datos?.tiendas[0]?.id || '';

  async function confirmar() {
    setError('');
    setEnviando(true);
    const pedido = aPedido(lineas, tienda, medioPago);
    intento.current = intentoPara(intento.current, pedido);
    sessionStorage.setItem('intento', JSON.stringify(intento.current));
    try {
      setOrden(await api.checkout(pedido, intento.current.clave));
      intento.current = null;
      sessionStorage.removeItem('intento');
      setLineas([]);
    } catch (e) {
      setError(e.status === 0 || e.status === 503 ? `${e.message} Puedes reintentar: la compra no se duplica.` : e.message);
    } finally {
      setEnviando(false);
    }
  }

  return (
    <>
      {orden && <Seguimiento api={api} inicial={orden} />}
      <div className="dos-columnas">
        <section>
          <h2>Catálogo</h2>
          {catalogo.cargando && <p>Cargando catálogo…</p>}
          {catalogo.error && <p className="error" role="alert">{catalogo.error} <button onClick={catalogo.recargar}>Reintentar</button></p>}
          {catalogo.datos?.categorias.map((c) => (
            <div key={c.nombre}>
              <h3>{c.nombre}</h3>
              <ul className="productos">
                {c.productos.map((p) => (
                  <li key={p.id}>
                    <span>{p.nombre}</span>
                    <span>{pesos(p.precioClp)}</span>
                    <button onClick={() => setLineas((actual) => agregar(actual, p))} aria-label={`Agregar ${p.nombre}`}>Agregar</button>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </section>

        <section className="tarjeta">
          <h2>Tu carrito</h2>
          {lineas.length === 0 ? (
            <p>El carrito está vacío.</p>
          ) : (
            <>
              <table>
                <tbody>
                  {lineas.map((l) => (
                    <tr key={l.productoId}>
                      <td>{l.nombre}</td>
                      <td>
                        <input
                          type="number" min="1" max={MAX_CANTIDAD} value={l.cantidad} aria-label={`Cantidad de ${l.nombre}`}
                          onChange={(e) => setLineas((actual) => cambiarCantidad(actual, l.productoId, e.target.value))}
                        />
                      </td>
                      <td>{pesos(l.precioClp * l.cantidad)}</td>
                      <td><button className="secundario" onClick={() => setLineas((actual) => quitar(actual, l.productoId))} aria-label={`Quitar ${l.nombre}`}>Quitar</button></td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <p className="total">Total: <strong>{pesos(total(lineas))}</strong></p>
              <label>Tienda
                <select value={tienda} onChange={(e) => setTienda(e.target.value)}>
                  {catalogo.datos?.tiendas.map((t) => <option key={t.id} value={t.id}>{t.nombre} ({t.ciudad})</option>)}
                </select>
              </label>
              <label>Medio de pago
                <select value={medioPago} onChange={(e) => setMedioPago(e.target.value)}>
                  <option value="débito">Débito</option>
                  <option value="crédito">Crédito</option>
                  <option value="efectivo">Efectivo</option>
                </select>
              </label>
              <button onClick={confirmar} disabled={enviando || !tienda}>{enviando ? 'Enviando…' : 'Confirmar compra'}</button>
            </>
          )}
          {error && <p className="error" role="alert">{error}</p>}
        </section>
      </div>
    </>
  );
}
