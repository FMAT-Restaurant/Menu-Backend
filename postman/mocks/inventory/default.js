const http = require('http');

const items = [
  ['Carne de res', 'kg'],
  ['Pollo', 'kg'],
  ['Carne de cerdo', 'kg'],
  ['Arroz', 'kg'],
  ['Frijol', 'kg'],
  ['Tomate', 'kg'],
  ['Cebolla', 'kg'],
  ['Queso', 'kg'],
  ['Leche', 'L'],
  ['Huevo', 'unit']
].map(([name, unit], index) => ({ _id: `665f1a2b3c4d5e6f7a8b9c${String(index + 1).padStart(2, '0')}`, name, unit }));

function reply(response, statusCode, body) {
  response.writeHead(statusCode, { 'Content-Type': 'application/json' });
  response.end(JSON.stringify(body));
}

function positiveInt(value, fallback) {
  if (value === null) return fallback;
  return /^\d+$/.test(value) && Number(value) <= 2147483647 ? Number(value) : 0;
}

http.createServer((request, response) => {
  const url = new URL(request.url, 'http://localhost');
  const path = url.pathname.replace(/^\/api\/v1(?=\/)/, '');
  const detail = /^\/items\/([^/]+)$/.exec(path);
  if (request.method === 'GET' && detail) {
    let id;
    try {
      id = decodeURIComponent(detail[1]);
    } catch {
      reply(response, 400, { statusCode: 400, message: 'Invalid encoded id', error: 'Bad Request' });
      return;
    }
    const item = items.find(candidate => candidate._id === id.toLowerCase());
    if (item) {
      reply(response, 200, { ...item, isActive: true, availableStock: 0, status: 'CRITICO' });
    } else {
      reply(response, 404, { statusCode: 404, message: `Item con id '${id}' no encontrado`, error: 'Not Found' });
    }
    return;
  }
  if (request.method !== 'GET' || path !== '/items') {
    reply(response, 404, { statusCode: 404, message: 'Endpoint not modeled', error: 'Not Found' });
    return;
  }

  const requestedPage = positiveInt(url.searchParams.get('page'), 1);
  const limit = positiveInt(url.searchParams.get('limit'), 20);
  if (!requestedPage || !limit || limit > 100) {
    reply(response, 400, { statusCode: 400, message: 'Invalid page or limit', error: 'Bad Request' });
    return;
  }
  const q = (url.searchParams.get('q') || '').trim().toLowerCase();
  const matches = items.filter(item => item.name.toLowerCase().includes(q));
  const total = matches.length;
  const totalPages = Math.max(1, Math.ceil(total / limit));
  const page = Math.min(requestedPage, totalPages);
  reply(response, 200, { items: matches.slice((page - 1) * limit, page * limit), total, page, limit, totalPages });
}).listen(Number(process.env.PORT || 4500));
