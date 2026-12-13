import { useEffect, useState } from 'react';
import { NavLink, Navigate, Route, Routes } from 'react-router-dom';
import Carrito from './pages/Carrito.jsx';
import Diagnostico from './pages/Diagnostico.jsx';
import MisCompras from './pages/MisCompras.jsx';
import Panel from './pages/Panel.jsx';

function useCarritoGuardado() {
  const [lineas, setLineas] = useState(() => JSON.parse(sessionStorage.getItem('carrito') ?? '[]'));
  useEffect(() => sessionStorage.setItem('carrito', JSON.stringify(lineas)), [lineas]);
  return [lineas, setLineas];
}

function Login({ auth }) {
  const [error, setError] = useState('');
  const entrar = (usuario) => Promise.resolve(auth.login(usuario)).catch((e) => setError(e.message));
  return (
    <main className="centrado">
      <h1>Ventas</h1>
      <p>Inicia sesión para comprar y ver las ventas confirmadas.</p>
      {auth.modo === 'dev' ? (
        <div className="fila">
          <button onClick={() => entrar('a')}>Entrar como Cliente A</button>
          <button className="secundario" onClick={() => entrar('b')}>Entrar como Cliente B</button>
        </div>
      ) : (
        <button onClick={() => entrar()}>Iniciar sesión con Microsoft</button>
      )}
      {error && <p className="error" role="alert">{error}</p>}
    </main>
  );
}

export default function App({ auth, api }) {
  const usuario = auth.usuario();
  const [lineas, setLineas] = useCarritoGuardado();
  if (!usuario) return <Login auth={auth} />;

  return (
    <>
      {auth.modo === 'dev' && <div className="aviso-dev">Modo desarrollo: tokens de prueba, sin Entra ID.</div>}
      <header>
        <strong>Ventas</strong>
        <nav>
          <NavLink to="/carrito">Carrito{lineas.length > 0 && ` (${lineas.length})`}</NavLink>
          <NavLink to="/mis-compras">Mis compras</NavLink>
          <NavLink to="/panel">Panel</NavLink>
          <NavLink to="/diagnostico">Diagnóstico</NavLink>
        </nav>
        <span className="usuario">{usuario.nombre}</span>
        <button className="secundario" onClick={() => { sessionStorage.removeItem('carrito'); auth.logout(); }}>Salir</button>
      </header>
      <main>
        <Routes>
          <Route path="/carrito" element={<Carrito api={api} lineas={lineas} setLineas={setLineas} />} />
          <Route path="/mis-compras" element={<MisCompras api={api} />} />
          <Route path="/panel" element={<Panel api={api} />} />
          <Route path="/diagnostico" element={<Diagnostico auth={auth} />} />
          <Route path="*" element={<Navigate to="/carrito" replace />} />
        </Routes>
      </main>
    </>
  );
}
