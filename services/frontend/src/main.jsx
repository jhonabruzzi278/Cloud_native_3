import React from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import App from './App.jsx';
import { crearApi } from './api.js';
import { crearAuth } from './auth/index.js';
import { leerConfig } from './config.js';
import './styles.css';

const raiz = createRoot(document.getElementById('root'));
const config = leerConfig();

const fallo = (mensaje) => raiz.render(<main className="centrado"><h1>No se puede iniciar</h1><p className="error">{mensaje}</p></main>);

if (config.faltan.length) {
  fallo(`Falta configuración en /config.js: ${config.faltan.join(', ')}.`);
} else {
  crearAuth(config)
    .then((auth) => {
      const api = crearApi({ apiBase: config.apiBase, auth });
      raiz.render(
        <React.StrictMode>
          <BrowserRouter>
            <App auth={auth} api={api} />
          </BrowserRouter>
        </React.StrictMode>,
      );
    })
    .catch((e) => fallo(e.message));
}
