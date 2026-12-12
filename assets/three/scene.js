import * as T from './three.js';
const { clamp, lerp, damp } = T.MathUtils;
let generation = -1,
  total = 0,
  serial = 0,
  active = false,
  painted = false,
  failed = false;
function send(action, id = -1) {
  return fetch('/event?action=' + action + '&g=' + generation + '&id=' + id + '&n=' + ++serial, {
    cache: 'no-store',
  }).catch(() => {});
}
function fail() {
  if (!failed) {
    failed = true;
    send('fail');
  }
}
addEventListener('error', fail);
addEventListener('unhandledrejection', fail);
const renderer = new T.WebGLRenderer({ antialias: true, alpha: false, powerPreference: 'low-power' });
const canvas = renderer.domElement;
document.body.append(canvas);
canvas.addEventListener('webglcontextlost', fail);
const scene = new T.Scene(),
  camera = new T.PerspectiveCamera(41, 1, 1, 30000),
  ray = new T.Raycaster();
scene.background = new T.Color(0x05070c);
let w,
  h,
  d,
  base,
  ratio,
  slow = 0,
  zoom = 1;
// Spend pixels on still artwork, with a bounded framebuffer on tablets.
function sharpRatio() {
  return Math.min(devicePixelRatio, 3, Math.sqrt(3600000 / (w * h)));
}
function resize() {
  w = innerWidth;
  h = innerHeight;
  if (!w || !h) return;
  d = h / (2 * Math.tan((41 * Math.PI) / 360));
  base = Math.max(w / 7, h * 0.104, Math.min(w * 0.296, h * 0.212));
  camera.aspect = w / h;
  camera.position.z = d;
  camera.updateProjectionMatrix();
  camera.updateMatrixWorld();
  ratio = sharpRatio();
  renderer.setPixelRatio(ratio);
  renderer.setSize(w, h, false);
  wake();
}
const shape = new T.Shape();
shape.moveTo(-0.445, -0.75);
for (const [x, y, u, v, a, b] of [
  [0.445, -0.75, 0.5, -0.75, 0.5, -0.695],
  [0.5, 0.695, 0.5, 0.75, 0.445, 0.75],
  [-0.445, 0.75, -0.5, 0.75, -0.5, 0.695],
  [-0.5, -0.695, -0.5, -0.75, -0.445, -0.75],
]) {
  shape.lineTo(x, y);
  shape.quadraticCurveTo(u, v, a, b);
}
const face = new T.ShapeGeometry(shape, 4);
const { position, uv } = face.attributes;
for (let i = 0; i < position.count; i++) uv.setXY(i, position.getX(i) + 0.5, position.getY(i) / 1.5 + 0.5);
const shell = new T.ExtrudeGeometry(shape, {
  depth: 0.024,
  curveSegments: 3,
  bevelSegments: 1,
  bevelThickness: 0.005,
  bevelSize: 0.005,
}).translate(0, 0, -0.03);
const rim = new T.MeshStandardMaterial({ color: 0x464952, roughness: 0.38, metalness: 0.36 });
const key = new T.DirectionalLight(0xffffff, 2.6);
key.position.set(-3, 5, 4);
scene.add(key, new T.AmbientLight(0xb9c4e0, 1));
const reflection = new T.Mesh(
  face,
  new T.ShaderMaterial({
    transparent: true,
    depthWrite: false,
    uniforms: { phase: { value: 0 } },
    vertexShader:
      'varying vec2 v;void main(){v=uv;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}',
    fragmentShader:
      'varying vec2 v;uniform float phase;void main(){float light=1.-smoothstep(0.,.24,abs(v.x+.45*v.y-1.5*phase));gl_FragColor=vec4(1.,1.,1.,.14*light);}',
  }),
);
reflection.position.z = 0.002;
const shadowMat = new T.MeshBasicMaterial({ color: 0x010205 });
const pool = [],
  cells = new Map(),
  cache = new Map(),
  loader = new T.TextureLoader();
let next = 0,
  lastRequest = -2000,
  inflight = 0,
  frame = 0,
  last = 0,
  moreAt = 0;
let x = 0,
  y = 0,
  vx = 0,
  vy = 0,
  held = null,
  chosen = null,
  progress = 0,
  direction = 0,
  press = 0;
let reduced = matchMedia('(prefers-reduced-motion:reduce)').matches;
const fingers = new Map();
function wake() {
  if (active && !failed && !frame && !document.hidden) frame = requestAnimationFrame(render);
}
function cell(col, row) {
  const key = col + ',' + row;
  let id = cells.get(key);
  if (id === undefined) {
    id = next++ % total;
  }
  cells.delete(key);
  cells.set(key, id);
  if (cells.size > 4096) cells.delete(cells.keys().next().value);
  return id;
}
function card(n) {
  if (!pool[n]) {
    const mesh = new T.Mesh(face, new T.MeshBasicMaterial({ color: 0x171c26 }));
    const shadow = new T.Mesh(face, shadowMat);
    shadow.position.set(0, -0.033, -0.04);
    shadow.scale.setScalar(1.04);
    mesh.add(new T.Mesh(shell, rim), shadow);
    scene.add(mesh);
    pool.push(mesh);
  }
  return pool[n];
}
const anisotropy = Math.min(4, renderer.capabilities.getMaxAnisotropy());
function request(id, width = 342, entry = {}) {
  entry.requested = width;
  entry.pending = true;
  cache.set(id, entry);
  inflight++;
  loader.load(
    '/image?g=' + generation + '&id=' + id + '&width=' + width,
    (tex) => {
      inflight--;
      if (cache.get(id) !== entry) {
        tex.dispose();
        wake();
        return;
      }
      const ar = tex.image.width / tex.image.height;
      tex.center.set(0.5, 0.5);
      tex.repeat.set(Math.min(1, 2 / (3 * ar)), Math.min(1, 1.5 * ar));
      tex.colorSpace = T.SRGBColorSpace;
      tex.anisotropy = anisotropy;
      entry.pending = false;
      if (entry.tex && entry.tex.image.width >= tex.image.width) tex.dispose();
      else {
        entry.tex?.dispose();
        entry.tex = tex;
      }
      wake();
    },
    undefined,
    () => {
      inflight--;
      entry.pending = false;
      entry.missing = !entry.tex;
      wake();
    },
  );
}
function render(now) {
  frame = 0;
  if (!active || !w || !h || failed) return;
  if (!total) {
    renderer.clear();
    return;
  }
  const ms = now - last,
    dt = clamp(ms / 1000, 0.001, 0.05);
  last = now;
  const moving = fingers.size || direction || Math.abs(vx) + Math.abs(vy) > .1;
  if (moving && ms < 110 && ms > 25) slow++;
  else slow = Math.max(0, slow - 1);
  const limit = sharpRatio();
  const target = !moving ? limit : slow > 12 ? Math.min(limit, 1.5) : ratio;
  if (target !== ratio) {
    ratio = target;
    renderer.setPixelRatio(ratio);
    slow = 0;
  }
  if (!fingers.size && !chosen) {
    const decay = Math.exp(-5.1 * dt);
    x += (vx * (1 - decay)) / 5.1;
    y += (vy * (1 - decay)) / 5.1;
    vx *= decay;
    vy *= decay;
    if (Math.abs(vx) < 0.25) {
      vx = 0;
      x = reduced ? Math.round(x) : damp(x, Math.round(x), 12, dt);
    }
    if (Math.abs(vy) < 0.25) {
      vy = 0;
      y = reduced ? Math.round(y) : damp(y, Math.round(y), 12, dt);
    }
    if (Math.abs(x - Math.round(x)) + Math.abs(y - Math.round(y)) + Math.abs(vx) + Math.abs(vy) > 0.0005)
      wake();
  }
  press = damp(press, held ? 1 : 0, 21, dt);
  if (held && press < 0.995) wake();
  if (direction) {
    progress = clamp(progress + direction * (reduced ? 1 : dt / 0.49), 0, 1);
    if (direction > 0 && progress === 1) {
      direction = 0;
      send('open', chosen.id);
    } else if (direction < 0 && progress === 0) {
      chosen = null;
      direction = 0;
    } else wake();
  }
  const t = progress * progress * (3 - 2 * progress);
  const size = base * zoom,
    rx = Math.max(w * 1.25, size * 5),
    ry = Math.max(h * 1.38, size * 6);
  const hx = Math.ceil((0.65 * w) / size + 0.55),
    hy = Math.ceil((0.411 * h) / size + 0.55);
  const used = new Set(),
    visible = [];
  const stagger = 0.225 * (1 - Math.cos(y * Math.PI));
  for (let j = -hy; j <= hy; j++)
    for (let i = -hx; i <= hx; i++) {
      const row = Math.round(y) + j,
        col = Math.round(x) + i;
      const a = ((col - x + (row & 1) * 0.45 - stagger) * size * 1.055) / rx;
      const b = ((row - y) * size * 1.555) / ry;
      const z = rx * (Math.cos(a) - 1) + ry * (Math.cos(b) - 1);
      const px = rx * Math.sin(a),
        py = ry * Math.sin(b);
      const distance = d / (d - z);
      if (Math.abs(px * distance) > w / 2 + size * 0.88 || Math.abs(py * distance) > h / 2 + size * 1.09)
        continue;
      visible.push({ col, row, a, b, z, px, py, dist: i * i + j * j });
    }
  visible.sort((a, b) => a.dist - b.dist);
  let loaded = 0;
  for (let n = 0; n < visible.length; n++) {
    const { col, row, a, b, z, px, py } = visible[n],
      m = card(n),
      id = cell(col, row);
    const picked = chosen && chosen.col === col && chosen.row === row;
    const touched = held && held.col === col && held.row === row;
    const lift = touched ? press : 0;
    m.userData = { id, col, row };
    m.visible = true;
    used.add(id);
    if (!cache.has(id) && inflight < (painted ? 6 : 10)) request(id);
    const entry = cache.get(id);
    if (entry) {
      cache.delete(id);
      cache.set(id, entry);
    }
    const map = entry?.tex || null;
    // Keep previews visible while the most prominent posters resolve at higher quality.
    if (!moving && painted && map && !entry.pending && inflight < 3 && n < 9) {
      const desired = size * ratio > 475 ? 780 : size * ratio > 200 ? 500 : 342;
      if (desired > entry.requested && map.image.width < desired) request(id, desired, entry);
    }
    if (map) loaded++;
    if (!!m.material.map !== !!map) m.material.needsUpdate = true;
    m.material.map = map;
    if (map) m.material.color.setScalar(picked ? 1 : (1 - 0.955 * t) * (held && !touched ? 0.76 : 1));
    else m.material.color.setHex(0x171c26);
    m.position.set(px, py, z + lift * size * 0.14);
    m.rotation.set(-b + lift * 0.035, a - lift * 0.045, 0);
    m.scale.setScalar(size * (1 + 0.055 * lift));
    if (picked) {
      // Native detail hero is 310dp tall, with a 102 x 152dp poster.
      const k = 0.48;
      m.position.set(lerp(px, (67 - w / 2) * k, t), lerp(py, (h / 2 - 226) * k, t), lerp(z, d * (1 - k), t));
      m.rotation.set(-b * (1 - t), a * (1 - t), 0);
      m.scale.setScalar(lerp(size, 102 * k, t) + Math.sin(t * Math.PI) * size * 0.24);
    }
    if (touched || picked) {
      if (reflection.parent !== m) m.add(reflection);
      reflection.material.uniforms.phase.value = picked ? t : lift * 0.65;
    } else if (reflection.parent === m) m.remove(reflection);
  }
  for (let n = visible.length; n < pool.length; n++) pool[n].visible = false;
  for (const [id, e] of cache) {
    if (cache.size <= Math.max(28, used.size + 3)) break;
    if (!used.has(id) && (e.tex || e.missing)) {
      e.tex?.dispose();
      cache.delete(id);
    }
  }
  if (next >= total - 12 && moreAt !== total && now - lastRequest > 1500) {
    moreAt = total;
    lastRequest = now;
    send('more');
  }
  renderer.render(scene, camera);
  if (!painted && loaded >= Math.min(total, 6, visible.length)) {
    painted = true;
    send('paint');
  }
  if (!painted && !inflight && visible.length && loaded) {
    painted = true;
    send('paint');
  }
  if (!loaded && !inflight && visible.length) fail();
}
function hit(e) {
  ray.setFromCamera({ x: (e.clientX / w) * 2 - 1, y: 1 - (e.clientY / h) * 2 }, camera);
  return ray.intersectObjects(
    pool.filter((m) => m.visible),
    false,
  )[0]?.object.userData;
}
let start,
  timer,
  pinch,
  firstTap = -1000;
function distance() {
  const [a, b] = fingers.values();
  return Math.max(1, Math.hypot(a.x - b.x, a.y - b.y));
}
function clearPress() {
  clearTimeout(timer);
  held = null;
  press = 0;
  wake();
}
canvas.onpointerdown = (e) => {
  if (chosen || !total) return;
  canvas.setPointerCapture(e.pointerId);
  fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  vx = vy = 0;
  clearPress();
  if (fingers.size === 1) {
    start = { x: e.clientX, y: e.clientY, time: performance.now(), moved: false };
    held = hit(e);
    if (held)
      timer = setTimeout(() => {
        if (held) {
          start.moved = true;
          send('menu', held.id);
          clearPress();
        }
      }, 510);
  } else {
    start.moved = true;
    pinch = zoom / distance();
  }
};
canvas.onpointermove = (e) => {
  const prev = fingers.get(e.pointerId);
  if (!prev || chosen) return;
  const now = performance.now(),
    dx = e.clientX - prev.x,
    dy = e.clientY - prev.y;
  if (!start.moved && Math.hypot(e.clientX - start.x, e.clientY - start.y) < 8) return;
  start.moved = true;
  clearPress();
  fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  if (fingers.size > 1) {
    zoom = clamp(distance() * pinch, 0.77, 2.45);
    return;
  }
  const sx = -dx / (base * zoom * 1.055),
    sy = dy / (base * zoom * 1.555);
  const speed = 1000 / Math.max(10, now - start.time);
  vx = clamp(sx * speed, -12, 12);
  vy = clamp(sy * speed, -10, 10);
  x += sx;
  y += sy;
  start.time = now;
};
canvas.onpointerup = canvas.onpointercancel = (e) => {
  if (!fingers.delete(e.pointerId)) return;
  if (reduced || performance.now() - start.time > 85 || e.type === 'pointercancel') vx = vy = 0;
  if (e.type === 'pointerup' && !start.moved && Math.hypot(e.clientX - start.x, e.clientY - start.y) < 8) {
    const target = hit(e);
    if (held && target?.id === held.id) {
      chosen = held;
      send('prepare', chosen.id);
      direction = 1;
    } else if (!target) {
      if (performance.now() - firstTap < 330) {
        x = y = 0;
        zoom = 1;
      }
      firstTap = performance.now();
    }
  }
  clearPress();
};
window.gallery = {
  catalog(g, count) {
    if (g !== generation) {
      generation = g;
      cells.clear();
      next = moreAt = 0;
      for (const e of cache.values()) e.tex?.dispose();
      cache.clear();
      x = y = vx = vy = progress = direction = 0;
      zoom = 1;
      chosen = null;
      fingers.clear();
      clearPress();
    }
    total = count;
    wake();
  },
  release() {
    fingers.clear();
    clearPress();
  },
  pause() {
    active = false;
    fingers.clear();
    clearPress();
    cancelAnimationFrame(frame);
    frame = 0;
  },
  resume(back) {
    active = true;
    if (back && chosen) direction = -1;
    wake();
  },
};
addEventListener('resize', resize);
document.addEventListener('visibilitychange', wake);
resize();
send('ready');
