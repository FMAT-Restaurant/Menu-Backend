// Firma un JWT RS256 de desarrollo para probar Menu con la verificación activa (BE-12).
// Solo desarrollo: en los demás entornos los tokens los emite Auth-Backend.
//
//   node scripts/dev-token.mjs <clave-privada.pem> [permiso ...]
//
// Sin permisos usa el comodín de administrador "*". iss y aud toman MENU_JWT_ISSUER y MENU_JWT_AUDIENCE si están
// definidas (los mismos valores por defecto que Menu). Vence en una hora.
import { createPrivateKey, sign } from 'node:crypto';
import { readFileSync } from 'node:fs';

const [file, ...permissions] = process.argv.slice(2);
if (!file) {
  console.error('Uso: node scripts/dev-token.mjs <clave-privada.pem> [permiso ...]');
  process.exit(1);
}
const key = createPrivateKey(readFileSync(file));
const now = Math.floor(Date.now() / 1000);
const part = (value) => Buffer.from(JSON.stringify(value)).toString('base64url');
const header = part({ alg: 'RS256', typ: 'JWT' });
const payload = part({
  sub: 'dev',
  iss: process.env.MENU_JWT_ISSUER || 'urn:fmat:restaurant:auth',
  aud: process.env.MENU_JWT_AUDIENCE || 'menu',
  iat: now,
  exp: now + 3600,
  permissions: permissions.length > 0 ? permissions : ['*'],
});
const signature = sign('sha256', Buffer.from(`${header}.${payload}`), key).toString('base64url');
console.log(`${header}.${payload}.${signature}`);
