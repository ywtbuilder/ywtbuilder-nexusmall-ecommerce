import http from 'node:http'
import https from 'node:https'
import path from 'node:path'
import { createReadStream, realpathSync } from 'node:fs'
import { realpath, stat } from 'node:fs/promises'
import { pipeline } from 'node:stream/promises'
import { pathToFileURL } from 'node:url'
import { parseArgs } from 'node:util'
import { createGzip } from 'node:zlib'

const contentTypes = {
  '.html': 'text/html; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
  '.json': 'application/json', '.map': 'application/json', '.txt': 'text/plain; charset=utf-8',
  '.svg': 'image/svg+xml', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png',
  '.gif': 'image/gif', '.webp': 'image/webp', '.avif': 'image/avif', '.ico': 'image/x-icon',
  '.woff': 'font/woff', '.woff2': 'font/woff2', '.ttf': 'font/ttf', '.wasm': 'application/wasm',
}

function inside(root, filename) {
  const relative = path.relative(root, filename)
  return relative !== '..' && !relative.startsWith('..' + path.sep) && !path.isAbsolute(relative)
}

async function findFile(root, filename) {
  try {
    const resolved = await realpath(filename)
    if (!inside(root, resolved)) return null
    const info = await stat(resolved)
    return info.isFile() ? { filename: resolved, info } : null
  } catch (error) {
    if (error.code === 'ENOENT' || error.code === 'ENOTDIR') return null
    throw error
  }
}

function acceptsGzip(header = '') {
  const weights = new Map()
  for (const entry of header.toLowerCase().split(',')) {
    const [coding, weight = '1'] = entry.trim().split(/\s*;\s*q\s*=\s*/)
    weights.set(coding, Number(weight))
  }
  return (weights.get('gzip') ?? weights.get('*') ?? 0) > 0
}

async function sendFile(req, res, root, { filename, info }) {
  const type = contentTypes[path.extname(filename).toLowerCase()] ?? 'application/octet-stream'
  const relative = path.relative(root, filename).split(path.sep).join('/')
  const fingerprinted = /^assets\/[^/]+-[\w-]{8}\.[\w.]+$/.test(relative)
  const etag = 'W/"' + info.size.toString(16) + '-' + Math.trunc(info.mtimeMs).toString(16) + '"'
  const compressible = info.size >= 1024 && /^(text\/|application\/json|image\/svg\+xml)/.test(type)
  res.setHeader('Content-Type', type)
  res.setHeader('Cache-Control', fingerprinted ? 'public, max-age=31536000, immutable' : 'no-cache')
  res.setHeader('ETag', etag)
  if (compressible) res.setHeader('Vary', 'Accept-Encoding')
  const validators = (req.headers['if-none-match'] ?? '').split(',').map(value => value.trim())
  if (validators.includes(etag) || validators.includes('*')) {
    res.writeHead(304).end()
    return
  }

  const gzip = compressible && acceptsGzip(req.headers['accept-encoding'])
  if (gzip) res.setHeader('Content-Encoding', 'gzip')
  else res.setHeader('Content-Length', info.size)
  if (req.method === 'HEAD') return res.end()

  const input = createReadStream(filename)
  if (gzip) await pipeline(input, createGzip(), res)
  else await pipeline(input, res)
}

function forwardedHeaders(headers) {
  const forwarded = { ...headers }
  const connectionTokens = (headers.connection ?? '').toLowerCase().split(',')
  for (const name of ['connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization',
    'te', 'trailer', 'transfer-encoding', 'upgrade', ...connectionTokens]) {
    delete forwarded[name.trim()]
  }
  return forwarded
}

function proxyRequest(req, res, target, requestPath) {
  const client = target.protocol === 'https:' ? https : http
  const headers = forwardedHeaders(req.headers)
  headers.host = target.host
  headers['x-forwarded-host'] = req.headers.host ?? ''
  headers['x-forwarded-proto'] = 'http'
  const upstream = client.request(target, { path: requestPath, method: req.method, headers }, response => {
    res.writeHead(response.statusCode, forwardedHeaders(response.headers))
    pipeline(response, res).catch(() => res.destroy())
  })
  upstream.on('error', () => {
    if (!res.headersSent && !res.destroyed) {
      res.writeHead(502, { 'Content-Type': 'application/json' }).end('{"code":502,"message":"Backend unavailable"}')
    } else {
      res.destroy()
    }
  })
  req.once('error', () => upstream.destroy())
  res.once('close', () => { if (!res.writableFinished) upstream.destroy() })
  req.pipe(upstream)
}

export function createFrontendHandler({ root, apiTarget, adminApiTarget, spaIndex = 'index.html' }) {
  const dist = realpathSync(root)
  const index = realpathSync(path.resolve(dist, spaIndex))
  if (!inside(dist, index)) throw new Error('SPA entry must be inside the build directory')
  const routes = [['/api', new URL(apiTarget)], ['/admin-api', new URL(adminApiTarget)]]

  return async (req, res) => {
    let url, pathname
    try {
      url = new URL(req.url, 'http://localhost')
      pathname = decodeURIComponent(url.pathname)
    } catch {
      return res.writeHead(400).end()
    }
    try {
      for (const [prefix, target] of routes) {
        if (url.pathname === prefix || url.pathname.startsWith(prefix + '/')) {
          return proxyRequest(req, res, target, (url.pathname.slice(prefix.length) || '/') + url.search)
        }
      }
      if (req.method !== 'GET' && req.method !== 'HEAD') {
        return res.writeHead(405, { Allow: 'GET, HEAD' }).end()
      }
      const filename = path.resolve(dist, '.' + pathname)
      if (/[\\:\0]/.test(pathname) || !inside(dist, filename)) return res.writeHead(403).end()
      let file = await findFile(dist, pathname.endsWith('/') ? path.join(filename, spaIndex) : filename)
      const accept = req.headers.accept ?? '*/*'
      if (!file && !pathname.startsWith('/assets/') && !path.posix.extname(pathname) &&
          (accept.includes('text/html') || accept.includes('*/*'))) {
        file = await findFile(dist, index)
      }
      if (!file) return res.writeHead(404).end()
      await sendFile(req, res, dist, file)
    } catch (error) {
      if (res.destroyed) return
      if (res.headersSent) return res.destroy()
      console.error(error.message)
      res.writeHead(500).end()
    }
  }
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  const { values } = parseArgs({ options: {
    root: { type: 'string', default: './dist' },
    port: { type: 'string', default: '8091' },
    name: { type: 'string', default: 'frontend-prod' },
    'api-target': { type: 'string', default: 'http://localhost:18080' },
    'admin-api-target': { type: 'string', default: 'http://localhost:18081' },
    'spa-index': { type: 'string', default: 'index.html' },
  } })
  const handler = createFrontendHandler({
    root: values.root, apiTarget: values['api-target'], adminApiTarget: values['admin-api-target'],
    spaIndex: values['spa-index'],
  })
  const port = Number(values.port)
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Invalid port')
  http.createServer(handler).listen(port, '127.0.0.1', () => {
    console.log('[' + values.name + '] serving ' + values.root + ' at http://localhost:' + port)
  })
}
