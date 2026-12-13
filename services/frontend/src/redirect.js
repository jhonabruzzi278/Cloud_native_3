// Página puente de MSAL 5: único redirect URI registrado en Entra ID. Entrega la respuesta del login a la app.
import { broadcastResponseToMainFrame } from '@azure/msal-browser/redirect-bridge';

broadcastResponseToMainFrame().catch((e) => {
  console.error('No se pudo procesar el retorno del login', e.errorCode ?? e.message);
  window.location.replace('/');
});
