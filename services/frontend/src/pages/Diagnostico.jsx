import { decodificarClaims } from '../claims.js';
import { useCarga } from '../useCarga.js';

const VISIBLES = ['aud', 'iss', 'scp', 'exp', 'oid', 'azp', 'ver'];

export default function Diagnostico({ auth }) {
  const claims = useCarga(async () => {
    const token = await auth.getToken();
    return token ? decodificarClaims(token) : null;
  }, [auth]);

  return (
    <section>
      <h2>Diagnóstico del access token</h2>
      <p className="nota">Claims del token que se envía a la API. El token completo no se muestra.</p>
      {claims.error && <p className="error">{claims.error}</p>}
      {claims.datos && (
        <table>
          <tbody>
            {VISIBLES.map((nombre) => (
              <tr key={nombre}>
                <th scope="row">{nombre}</th>
                <td><code>{nombre === 'exp' ? `${claims.datos.exp} (${new Date(claims.datos.exp * 1000).toLocaleString('es-CL')})` : String(claims.datos[nombre] ?? '—')}</code></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
