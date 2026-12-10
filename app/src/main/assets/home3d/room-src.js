import * as THREE from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { VRMLoaderPlugin, VRMUtils } from '@pixiv/three-vrm';

const container = document.getElementById('scene');
const errorBox = document.getElementById('error');
const loadingBox = document.getElementById('loading');
const GRID = 8;
const TILE = 1;
const models = new Map();
const instances = new Map();
const loader = new GLTFLoader();
loader.register((parser) => new VRMLoaderPlugin(parser));
const raycaster = new THREE.Raycaster();
const pointer = new THREE.Vector2();
let bridge = null;
let snapshot = null;
let selectedId = null;
let characterSelected = false;
let editMode = true;
let disposed = false;
let paused = false;
let snapshotVersion = 0;
let characterFailureVersion = -1;
let lastSnapshot = null;
let motionReduced = !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
let needsRender = true;
let frameHandle = 0;
let renderCount = 0;
let totalRenderMs = 0;
let maxRenderMs = 0;
let lastRenderMs = 0;
let framing = null;
let character = null;
let characterVersion = 0;
let characterRequest = 0;
let clockTime = 0;
let previousFrameTime = performance.now();
let lastFrameRender = 0;
const renderSamples = [];

function send(message) {
  const target = bridge || (window.LilyHome && typeof window.LilyHome.onEvent === 'function' ? window.LilyHome : null);
  if (target) {
    target.onEvent(JSON.stringify(message));
  } else {
    window.__homeEvents = window.__homeEvents || [];
    window.__homeEvents.push(message);
  }
}

function fail(reason) {
  window.__lastError = reason?.stack || String(reason);
  errorBox.style.display = 'grid';
  errorBox.textContent = reason || '房间暂时无法显示';
  send({ action: 'error', reason: String(reason || 'render_error').slice(0, 160) });
}

try {
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0xf7f5f8);
  const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: false, powerPreference: 'low-power' });
  renderer.setPixelRatio(motionReduced ? 1 : Math.min(window.devicePixelRatio || 1, 2));
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFShadowMap;
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.08;
  container.appendChild(renderer.domElement);

  const camera = new THREE.OrthographicCamera(-7, 7, 7, -7, 0.1, 100);
  camera.position.set(11, 12, 13);
  camera.lookAt(4, 0.4, 4);

  const hemi = new THREE.HemisphereLight(0xfff8ff, 0x8b817d, 2.1);
  scene.add(hemi);
  const sun = new THREE.DirectionalLight(0xfff4e8, 2.6);
  sun.position.set(3, 12, 7);
  sun.castShadow = true;
  sun.shadow.mapSize.set(1024, 1024);
  sun.shadow.camera.left = -9;
  sun.shadow.camera.right = 9;
  sun.shadow.camera.top = 9;
  sun.shadow.camera.bottom = -9;
  scene.add(sun);

  const floorMat = new THREE.MeshStandardMaterial({ color: 0xe8ded4, roughness: 0.92 });
  const wallMat = new THREE.MeshStandardMaterial({ color: 0xf3edf4, roughness: 0.96 });
  const trimMat = new THREE.MeshStandardMaterial({ color: 0xd2c2cb, roughness: 0.9 });
  const floor = new THREE.Mesh(new THREE.BoxGeometry(8, 0.16, 8), floorMat);
  floor.position.set(4, -0.08, 4);
  floor.receiveShadow = true;
  scene.add(floor);
  const backWall = new THREE.Mesh(new THREE.BoxGeometry(8, 3.6, 0.12), wallMat);
  backWall.position.set(4, 1.8, -0.06);
  backWall.receiveShadow = true;
  scene.add(backWall);
  const sideWall = new THREE.Mesh(new THREE.BoxGeometry(0.12, 3.6, 8), wallMat);
  sideWall.position.set(-0.06, 1.8, 4);
  sideWall.receiveShadow = true;
  scene.add(sideWall);
  const backTrim = new THREE.Mesh(new THREE.BoxGeometry(8, 0.12, 0.16), trimMat);
  backTrim.position.set(4, 0.12, 0.03);
  scene.add(backTrim);
  const sideTrim = new THREE.Mesh(new THREE.BoxGeometry(0.16, 0.12, 8), trimMat);
  sideTrim.position.set(0.03, 0.12, 4);
  scene.add(sideTrim);

  const gridPoints = [];
  for (let i = 0; i <= 8; i++) {
    gridPoints.push(new THREE.Vector3(i, 0.008, 0), new THREE.Vector3(i, 0.008, 8));
    gridPoints.push(new THREE.Vector3(0, 0.008, i), new THREE.Vector3(8, 0.008, i));
  }
  const gridGeometry = new THREE.BufferGeometry().setFromPoints(gridPoints);
  const grid = new THREE.LineSegments(
    gridGeometry,
    new THREE.LineBasicMaterial({ color: 0xb7a7b5, transparent: true, opacity: 0.22 }),
  );
  scene.add(grid);

  const selection = new THREE.BoxHelper(new THREE.Object3D(), 0x83608c);
  selection.visible = false;
  scene.add(selection);

  function disposeTemplate(model) {
    model.traverse((node) => {
      if (node.geometry) node.geometry.dispose();
      // SkinnedMesh 的骨骼矩阵纹理由 Skeleton 持有，不在 geometry/material 上。
      node.skeleton?.dispose();
      const list = Array.isArray(node.material) ? node.material : node.material ? [node.material] : [];
      for (const material of list) {
        for (const value of Object.values(material)) if (value?.isTexture) value.dispose();
        material.dispose();
      }
    });
  }

  async function loadModel(item) {
    if (models.has(item.itemId)) return models.get(item.itemId);
    const gltf = await loader.loadAsync(item.modelPath);
    const model = gltf.scene;
    if (disposed) {
      disposeTemplate(model);
      return null;
    }
    model.traverse((child) => {
      if (child.isMesh) {
        child.castShadow = true;
        child.receiveShadow = true;
      }
    });
    models.set(item.itemId, model);
    return model;
  }

  function placementPosition(p) {
    return new THREE.Vector3(p.x + 0.5, 0.012, p.y + 0.5);
  }

  function removeInstance(id) {
    const entry = instances.get(id);
    if (!entry) return;
    scene.remove(entry.group);
    instances.delete(id);
  }

  async function applySnapshot(next) {
    if (disposed || !next || !Array.isArray(next.items) || !Array.isArray(next.catalog)) return;
    const version = ++snapshotVersion;
    lastSnapshot = next;
    snapshot = next;
    editMode = next.editMode !== false;
    selectedId = next.selectedId || null;
    characterSelected = !!next.characterSelected;
    const wanted = new Set(next.items.map((item) => item.instanceId));
    for (const id of [...instances.keys()]) if (!wanted.has(id)) removeInstance(id);

    for (const item of next.items) {
      const definition = next.catalog.find((x) => x.itemId === item.itemId);
      if (!definition) throw new Error(`未知家具目录: ${item.itemId}`);
      if (version !== snapshotVersion || disposed) return;
      let entry = instances.get(item.instanceId);
      if (!entry) {
        if (!definition.modelPath) throw new Error(`缺少模型路径: ${item.itemId}`);
        const template = await loadModel(definition);
        if (!template || version !== snapshotVersion || disposed || instances.has(item.instanceId)) continue;
        const group = template.clone(true);
        group.userData.instanceId = item.instanceId;
        entry = { group, item };
        instances.set(item.instanceId, entry);
        scene.add(group);
      }
      if (version !== snapshotVersion) continue;
      entry.item = item;
      entry.definition = definition;
      const isWall = definition.layer === 'WALL';
      const rotated = (item.rotation || 0) === 90 || (item.rotation || 0) === 270;
      const width = rotated ? (definition.depth || 1) : (definition.width || 1);
      const depth = rotated ? (definition.width || 1) : (definition.depth || 1);
      entry.group.position.set(
        isWall ? item.x + 0.5 : item.x + width / 2,
        isWall ? 1.7 : 0.012,
        isWall ? 0.10 : item.y + depth / 2,
      );
      entry.group.rotation.y = THREE.MathUtils.degToRad(item.rotation || 0);
      if (isWall) entry.group.rotation.y = 0;
    }
    if (version === snapshotVersion) {
      updateSelection();
      characterFailureVersion = -1;
      await applyCharacter(next.character, !!next.walking, next.reactionToken || 0);
      if (version !== snapshotVersion) return;
      if (next.characterSelected && character) {
        selection.setFromObject(character.group);
        selection.visible = true;
      }
      invalidate();
    }
  }

  function updateSelection() {
    const entry = selectedId && instances.get(selectedId);
    if (!entry || !editMode) {
      selection.visible = false;
      return;
    }
    selection.setFromObject(entry.group);
    selection.visible = true;
    invalidate();
  }

  function characterAnchor(data) {
    if (data.pose === 'SIT' && data.seatInstanceId) {
      const seat = instances.get(data.seatInstanceId);
      if (seat) {
        const item = seat.item;
        const definition = seat.definition;
        const rotation = item.rotation || 0;
        const rotated = rotation === 90 || rotation === 270;
        const width = rotated ? (definition.depth || 1) : (definition.width || 1);
        const depth = rotated ? (definition.width || 1) : (definition.depth || 1);
        // 网格锚点决定坐在沙发哪一侧；座面高度按 KayKit 沙发约 0.5m。
        const anchorX = Number.isFinite(data.seatAnchorX) ? data.seatAnchorX + 0.5 : item.x + width / 2;
        const anchorY = Number.isFinite(data.seatAnchorY) ? data.seatAnchorY + 0.5 : item.y + depth / 2;
        if (rotation === 0) return new THREE.Vector3(anchorX, 0.50, item.y + depth - 0.62);
        if (rotation === 180) return new THREE.Vector3(anchorX, 0.50, item.y + 0.62);
        if (rotation === 90) return new THREE.Vector3(item.x + width - 0.62, 0.50, anchorY);
        return new THREE.Vector3(item.x + 0.62, 0.50, anchorY);
      }
    }
    return new THREE.Vector3(data.x + 0.5, 0.012, data.y + 0.5);
  }

  function setCharacterAction(name, fade = 0.18) {
    if (!character || !character.mixer || !character.actions.has(name) || character.actionName === name) return;
    const next = character.actions.get(name);
    const previous = character.current;
    next.reset().setEffectiveTimeScale(1).setEffectiveWeight(1).play();
    if (previous && previous !== next) previous.fadeOut(fade);
    next.fadeIn(fade);
    character.current = next;
    character.actionName = name;
  }

  function unloadCharacter(entry) {
    if (!entry) return;
    scene.remove(entry.group);
    entry.mixer?.stopAllAction();
    entry.actions?.forEach(action => action.stop());
    if (entry.vrm) {
      try {
        entry.vrm.springBoneManager?.reset();
        VRMUtils.deepDispose(entry.group);
      } catch (_) {}
    }
    disposeTemplate(entry.group);
  }

  const VRM_CAPABILITIES = Object.freeze({
    idle: true, walk: false, sit: false, cheer: false, naturalStand: true,
  });

  function visibleModelBounds(root) {
    root.updateMatrixWorld(true);
    const result = new THREE.Box3();
    const temp = new THREE.Box3();
    root.traverse((node) => {
      if (!node.isMesh || !node.visible) return;
      if (node.isSkinnedMesh) {
        node.computeBoundingBox();
        if (!node.boundingBox || node.boundingBox.isEmpty()) return;
        temp.copy(node.boundingBox).applyMatrix4(node.matrixWorld);
      } else {
        if (!node.geometry) return;
        node.geometry.computeBoundingBox();
        if (!node.geometry.boundingBox) return;
        temp.copy(node.geometry.boundingBox).applyMatrix4(node.matrixWorld);
      }
      result.union(temp);
    });
    return result;
  }

  function normalizeVrm(vrm, wrapper) {
    VRMUtils.rotateVRM0(vrm);
    const humanoid = vrm.humanoid;
    if (!humanoid) throw new Error('missing_humanoid');
    for (const side of ['left', 'right']) {
      const arm = humanoid.getNormalizedBoneNode(`${side}UpperArm`);
      const lower = humanoid.getNormalizedBoneNode(`${side}LowerArm`);
      if (arm && lower) {
        const a = arm.getWorldPosition(new THREE.Vector3());
        const b = lower.getWorldPosition(new THREE.Vector3());
        const dx = b.x - a.x;
        arm.rotation.z = -Math.sign(dx || (side === 'left' ? 1 : -1)) * 1.18;
      }
    }
    humanoid.update();
    vrm.update(0);
    wrapper.updateMatrixWorld(true);
    const box = visibleModelBounds(wrapper);
    const size = box.getSize(new THREE.Vector3());
    if (![size.x, size.y, size.z].every(Number.isFinite) || size.y <= 0.05 || size.y > 1000) {
      throw new Error('invalid_bounds');
    }
    const scale = 1.55 / size.y;
    wrapper.scale.setScalar(scale);
    wrapper.updateMatrixWorld(true);
    const scaledBox = visibleModelBounds(wrapper);
    const center = scaledBox.getCenter(new THREE.Vector3());
    const correction = new THREE.Group();
    wrapper.position.x -= center.x;
    wrapper.position.z -= center.z;
    wrapper.position.y -= scaledBox.min.y;
    correction.add(wrapper);
    return correction;
  }

  async function applyCharacter(data, walking, reactionToken) {
    const version = ++characterVersion;
    if (!data) {
      unloadCharacter(character);
      character = null;
      return;
    }
    const avatarHash = data.avatarSha256 || null;
    const characterKey = avatarHash ? `vrm:${avatarHash}` : `preset:${data.appearance}`;
    if (!character || character.key !== characterKey) {
      const previous = character;
      character = null;
      unloadCharacter(previous);
      const modelPath = avatarHash ? `/home3d/avatar/${avatarHash}.vrm` : data.modelPath;
      if (!modelPath || (avatarHash && !/^[a-f0-9]{64}$/.test(avatarHash))) throw new Error('missing_character_model');
      loadingBox.style.display = 'block';
      loadingBox.textContent = avatarHash ? '正在本地加载自定义形象…' : '角色正在走进房间…';
      let gltf = null;
      let released = false;
      const releaseGltf = () => {
        if (!gltf || released) return;
        released = true;
        try { if (gltf.userData?.vrm) VRMUtils.deepDispose(gltf.scene); } catch (_) {}
        disposeTemplate(gltf.scene);
      };
      let loadTimer = 0;
      let timedOut = false;
      const loading = loader.loadAsync(modelPath).then((result) => {
        if (timedOut || version !== characterVersion || disposed) {
          gltf = result;
          releaseGltf();
          return null;
        }
        return result;
      });
      try {
        gltf = await Promise.race([
          loading,
          new Promise((_, reject) => {
            loadTimer = setTimeout(() => {
              timedOut = true;
              reject(new Error('avatar_load_timeout'));
            }, 30000);
          }),
        ]);
        clearTimeout(loadTimer);
        if (!gltf) return;
      } catch (e) {
        clearTimeout(loadTimer);
        // 同 hash 的新请求也会增加 version；旧请求失败不能关闭新 loading 或回滚新形象。
        if (version === characterVersion && !disposed) {
          loadingBox.style.display = 'none';
          if (avatarHash) {
            characterFailureVersion = snapshotVersion;
            send({ action: 'avatarFailed', protocol: 1, sha256: avatarHash, reason: 'load_failed' });
          }
        }
        return;
      }
      if (version !== characterVersion || disposed) {
        releaseGltf();
        return;
      }
      loadingBox.style.display = 'none';
      const vrm = avatarHash ? gltf.userData.vrm : null;
      if (avatarHash && !vrm) {
        releaseGltf();
        characterFailureVersion = snapshotVersion;
        send({ action: 'avatarFailed', protocol: 1, sha256: avatarHash, reason: 'missing_vrm' });
        return;
      }
      let group;
      try {
        group = vrm ? normalizeVrm(vrm, gltf.scene) : gltf.scene;
        if (!vrm) group.scale.setScalar(0.64);
      } catch (e) {
        releaseGltf();
        if (avatarHash) {
          characterFailureVersion = snapshotVersion;
          send({ action: 'avatarFailed', protocol: 1, sha256: avatarHash, reason: 'normalize_failed' });
        }
        return;
      }
      group.traverse((child) => {
        if (child.isMesh) {
          child.castShadow = true;
          child.receiveShadow = true;
          child.frustumCulled = false;
        }
      });
      const mixer = vrm ? null : new THREE.AnimationMixer(group);
      const actions = new Map();
      if (!vrm) for (const clip of gltf.animations) actions.set(clip.name, mixer.clipAction(clip));
      character = {
        key: characterKey,
        appearance: data.appearance,
        avatarHash,
        vrm,
        group,
        mixer,
        actions,
        capabilities: vrm ? { ...VRM_CAPABILITIES } : { idle: true, walk: true, sit: true, cheer: true, naturalStand: false },
        current: null,
        actionName: null,
        data,
        target: characterAnchor(data),
        reactionUntil: 0,
      };
      group.position.copy(character.target);
      scene.add(group);
      if (vrm) {
        vrm.humanoid.update();
        vrm.update(0);
        renderer.render(scene, camera);
        send({
          action: 'avatarLoaded', protocol: 1, sha256: avatarHash,
          capabilities: character.capabilities,
        });
      }
    }
    if (version !== characterVersion || !character) return;
    character.data = data;
    character.target = characterAnchor(data);
    if (reactionToken && reactionToken !== character.lastReaction) {
      character.lastReaction = reactionToken;
      character.reactionUntil = clockTime + 1.5;
    }
    character.walkingRequested = !!walking;
    if (motionReduced && data.pose !== 'SIT' && character.group.position.distanceTo(character.target) > 0.015) {
      // 减少动态效果时不做长插值；直接落到权威网格，避免只渲染半帧。
      character.group.position.copy(character.target);
      character.group.rotation.y = THREE.MathUtils.degToRad(data.rotation || 0);
    }
    if (data.pose === 'SIT' || character.vrm) {
      if (character.vrm) character.group.position.lerp(character.target, motionReduced ? 1 : 0.22);
      else character.group.position.copy(character.target);
      const targetAngle = THREE.MathUtils.degToRad(data.rotation || 0);
      let difference = targetAngle - character.group.rotation.y;
      while (difference > Math.PI) difference -= Math.PI * 2;
      while (difference < -Math.PI) difference += Math.PI * 2;
      if (Math.abs(difference) < 0.002) character.group.rotation.y = targetAngle;
      else character.group.rotation.y += difference * (motionReduced ? 1 : 0.22);
    }
    updateCharacterSelection();
    invalidate();
  }

  function updateCharacter(delta) {
    if (!character) return;
    let moving = false;
    if (character.data.pose !== 'SIT') {
      const distance = character.group.position.distanceTo(character.target);
      if (distance > 0.015) {
        const direction = character.target.clone().sub(character.group.position);
        direction.y = 0;
        direction.normalize();
        const step = Math.min(distance, delta * 2.8);
        character.group.position.addScaledVector(direction, step);
        const targetAngle = Math.atan2(direction.x, direction.z);
        const current = character.group.rotation.y;
        let difference = targetAngle - current;
        while (difference > Math.PI) difference -= Math.PI * 2;
        while (difference < -Math.PI) difference += Math.PI * 2;
        character.group.rotation.y = current + difference * Math.min(1, delta * 12);
        moving = true;
      } else {
        character.group.position.copy(character.target);
        const targetRotation = THREE.MathUtils.degToRad(character.data.rotation || 0);
        let difference = targetRotation - character.group.rotation.y;
        while (difference > Math.PI) difference -= Math.PI * 2;
        while (difference < -Math.PI) difference += Math.PI * 2;
        if (Math.abs(difference) < 0.002) character.group.rotation.y = targetRotation;
        else character.group.rotation.y += difference * Math.min(1, delta * 12);
      }
    }
    if (character.data.pose === 'SIT') {
      setCharacterAction('Sit_Chair_Idle');
    } else if (moving || character.walkingRequested) {
      setCharacterAction('Walking_A');
    } else if (clockTime < character.reactionUntil) {
      setCharacterAction('Cheer');
    } else {
      setCharacterAction('Idle');
    }
    character.mixer?.update(delta);
    if (character.vrm && characterSelected && !selectedId) updateCharacterSelection();
    if (moving || (character.vrm && character.group.position.distanceTo(character.target) > 0.015) || (!character.vrm && character.actionName === 'Walking_A') || (!character.vrm && clockTime < character.reactionUntil)) invalidate();
  }

  function updateCharacterSelection() {
    if (!character) {
      selection.visible = false;
      return;
    }
    const active = !selectedId && characterSelected && editMode;
    if (character.vrm) {
      if (active && !character.footRing) {
        const ring = new THREE.Mesh(
          new THREE.RingGeometry(0.34, 0.39, 40),
          new THREE.MeshBasicMaterial({ color: 0x83608c, transparent: true, opacity: 0.78, side: THREE.DoubleSide }),
        );
        ring.rotation.x = -Math.PI / 2;
        ring.position.y = 0.018;
        character.group.add(ring);
        character.footRing = ring;
      }
      if (character.footRing) character.footRing.visible = active;
      selection.visible = false;
    } else {
      if (character.footRing) {
        character.group.remove(character.footRing);
        character.footRing.geometry.dispose();
        character.footRing.material.dispose();
        character.footRing = null;
      }
      selection.setFromObject(character.group);
      selection.visible = active;
    }
    invalidate();
  }

  function pick(event) {
    if (!editMode) return null;
    const rect = renderer.domElement.getBoundingClientRect();
    pointer.x = ((event.clientX - rect.left) / rect.width) * 2 - 1;
    pointer.y = -((event.clientY - rect.top) / rect.height) * 2 + 1;
    raycaster.setFromCamera(pointer, camera);
    const roots = [...instances.values()].map((x) => x.group);
    if (character) roots.push(character.group);
    const hits = raycaster.intersectObjects(roots, true);
    for (const hit of hits) {
      let node = hit.object;
      while (node && !node.userData.instanceId && node !== character?.group) node = node.parent;
      if (node === character?.group) return { character: true };
      if (node?.userData.instanceId) return { instanceId: node.userData.instanceId };
    }
    return null;
  }

  const floorRay = new THREE.Raycaster();
  const floorPlane = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0);
  const floorPoint = new THREE.Vector3();

  function gridAt(event) {
    const rect = renderer.domElement.getBoundingClientRect();
    pointer.x = ((event.clientX - rect.left) / rect.width) * 2 - 1;
    pointer.y = -((event.clientY - rect.top) / rect.height) * 2 + 1;
    floorRay.setFromCamera(pointer, camera);
    if (!floorRay.ray.intersectPlane(floorPlane, floorPoint)) return null;
    // 模拟人生风格：直接用浮点坐标（不格对齐），夹到 0..8 范围
    const x = Math.max(0.25, Math.min(GRID - 0.25, floorPoint.x));
    const y = Math.max(0.25, Math.min(GRID - 0.25, floorPoint.z));
    return { x, y };
  }

  let down = null;
  let pointermoveHandler = null;

  // 拖拽中实时发送 Move（模拟人生核心交互）
  function handlePointerMove(event) {
    if (!selectedId) return;
    if (!down || Math.hypot(event.clientX - down.x, event.clientY - down.y) <= 4) return;
    const grid = gridAt(event);
    if (grid) {
      send({ action: 'move', instanceId: selectedId, x: grid.x, y: grid.y });
      const selected = instances.get(selectedId);
      if (selected) {
        selected.item.position.x = grid.x;
        selected.item.position.z = grid.y;
      }
    }
  }

  renderer.domElement.addEventListener('pointerdown', (event) => {
    down = { x: event.clientX, y: event.clientY };
    pointermoveHandler = handlePointerMove;
    renderer.domElement.addEventListener('pointermove', pointermoveHandler);
  });
  renderer.domElement.addEventListener('pointerup', (event) => {
    if (pointermoveHandler) {
      renderer.domElement.removeEventListener('pointermove', pointermoveHandler);
      pointermoveHandler = null;
    }
    if (!down || Math.hypot(event.clientX - down.x, event.clientY - down.y) > 8) {
      down = null;
      return;
    }
    const picked = pick(event);
    if (picked?.character) {
      characterSelected = true;
      selectedId = null;
      updateSelection();
      updateCharacterSelection();
      send({ action: 'reactCharacter' });
      sendBubbleForSelected();
      return;
    }
    if (picked?.instanceId) {
      const id = picked.instanceId;
      selectedId = id;
      characterSelected = false;
      updateSelection();
      selection.visible = true;
      send({ action: 'select', instanceId: id });
      sendBubbleForSelected();
      return;
    }
    const grid = gridAt(event);
    if (selectedId && grid) {
      send({ action: 'move', instanceId: selectedId, x: grid.x, y: grid.y });
      return;
    }
    if (characterSelected && grid) {
      send({ action: 'walk', x: grid.x, y: grid.y });
      return;
    }
    selectedId = null;
    characterSelected = false;
    selection.visible = false;
    send({ action: 'select', instanceId: null });
    send({ action: 'clearBubble' });
  });

  // 把 3D 世界坐标转换成 0-1 归一化的屏幕坐标（相对 renderer 宽高）
  const _screenVec = new THREE.Vector3();
  function worldToScreen(worldVec) {
    _screenVec.copy(worldVec);
    _screenVec.project(camera);
    const w = renderer.domElement.clientWidth || 1;
    const h = renderer.domElement.clientHeight || 1;
    return {
      x: (_screenVec.x * 0.5 + 0.5) * w,
      y: (1 - (_screenVec.y * 0.5 + 0.5)) * h,
    };
  }

  function sendBubbleForSelected() {
    const root = characterSelected ? character?.group : (selectedId ? instances.get(selectedId)?.group : null);
    if (!root) {
      send({ action: 'clearBubble' });
      return;
    }
    const pos = new THREE.Vector3();
    root.updateMatrixWorld(true);
    pos.copy(root.position);
    pos.y += 1.2; // 气泡挂在对象头顶偏上
    const { x, y } = worldToScreen(pos);
    send({ action: 'bubbleAnchor', bubbleX: x, bubbleY: y });
  }

  renderer.domElement.addEventListener('pointerdown', (event) => {
    down = { x: event.clientX, y: event.clientY };
  });
  renderer.domElement.addEventListener('pointerup', (event) => {
    if (!down || Math.hypot(event.clientX - down.x, event.clientY - down.y) > 8) return;
    const picked = pick(event);
    if (picked?.character) {
      characterSelected = true;
      selectedId = null;
      updateSelection();
      updateCharacterSelection();
      send({ action: 'reactCharacter' });
      sendBubbleForSelected();
      return;
    }
    if (picked?.instanceId) {
      const id = picked.instanceId;
      selectedId = id;
      characterSelected = false;
      updateSelection();
      selection.visible = true;
      send({ action: 'select', instanceId: id });
      sendBubbleForSelected();
      return;
    }
    const grid = gridAt(event);
    if (selectedId) {
      const selected = instances.get(selectedId);
      const definition = selected?.definition;
      if (grid && definition) {
        const rotation = selected.item.rotation || 0;
        const rotated = rotation === 90 || rotation === 270;
        const width = rotated ? (definition.depth || 1) : (definition.width || 1);
        const depth = rotated ? (definition.width || 1) : (definition.depth || 1);
        const x = Math.max(0, grid.x - Math.floor(width / 2));
        const y = Math.max(0, grid.y - Math.floor(depth / 2));
        send({ action: 'move', instanceId: selectedId, x, y });
      }
      return;
    }
    if (characterSelected && grid) {
      send({ action: 'walk', x: grid.x, y: grid.y });
      return;
    }
    selectedId = null;
    characterSelected = false;
    selection.visible = false;
    send({ action: 'select', instanceId: null });
    send({ action: 'clearBubble' });
  });

  const frameCorners = [];
  for (const x of [-0.18, 8.18]) {
    for (const y of [-0.20, 4.20]) {
      for (const z of [-0.18, 8.18]) frameCorners.push(new THREE.Vector3(x, y, z));
    }
  }

  function resize() {
    const w = Math.max(1, container.clientWidth || window.innerWidth);
    const h = Math.max(1, container.clientHeight || window.innerHeight);
    const aspect = w / h;
    camera.updateMatrixWorld(true);
    let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
    const viewPoint = new THREE.Vector3();
    for (const corner of frameCorners) {
      viewPoint.copy(corner).applyMatrix4(camera.matrixWorldInverse);
      minX = Math.min(minX, viewPoint.x);
      maxX = Math.max(maxX, viewPoint.x);
      minY = Math.min(minY, viewPoint.y);
      maxY = Math.max(maxY, viewPoint.y);
    }
    const centerX = (minX + maxX) / 2;
    const centerY = (minY + maxY) / 2;
    const roomWidth = maxX - minX;
    const roomHeight = maxY - minY;
    const viewHeight = Math.max(roomHeight, roomWidth / aspect) * 1.08;
    const viewWidth = viewHeight * aspect;
    camera.left = centerX - viewWidth / 2;
    camera.right = centerX + viewWidth / 2;
    camera.top = centerY + viewHeight / 2;
    camera.bottom = centerY - viewHeight / 2;
    camera.updateProjectionMatrix();
    framing = { left: camera.left, right: camera.right, top: camera.top, bottom: camera.bottom, width: w, height: h };
    renderer.setSize(w, h, true);
    invalidate();
  }
  window.addEventListener('resize', resize);
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) window.Home3D?.pause();
    else window.Home3D?.resume();
  });
  const resizeObserver = new ResizeObserver(resize);
  resizeObserver.observe(container);
  resize();

  function frame(now) {
    frameHandle = 0;
    if (disposed || paused) return;
    const delta = Math.min(0.1, Math.max(0, (now - previousFrameTime) / 1000));
    previousFrameTime = now;
    clockTime += delta;
    const vrmTurnDifference = character?.vrm ? Math.abs(
      THREE.MathUtils.euclideanModulo(
        character.data.rotation * Math.PI / 180 - character.group.rotation.y + Math.PI,
        Math.PI * 2,
      ) - Math.PI,
    ) : 0;
    const animating = character && !motionReduced && (
      character.vrm ? character.group.position.distanceTo(character.target) > 0.015 || vrmTurnDifference > 0.002 :
      (character.data?.pose === 'STAND' || character.walkingRequested ||
        clockTime < character.reactionUntil || character.group.position.distanceTo(character.target) > 0.015)
    );
    if (animating) updateCharacter(delta);
    if (!needsRender && !animating) return;
    const frameInterval = character && (character.group.position.distanceTo(character.target) > 0.015 || character.walkingRequested) ? 32 : 66;
    if (animating && now - lastFrameRender < frameInterval) {
      frameHandle = requestAnimationFrame(frame);
      return;
    }
    if (!animating) updateCharacter(delta);
    lastFrameRender = now;
    const started = performance.now();
    renderer.render(scene, camera);
    const elapsed = performance.now() - started;
    renderCount++;
    totalRenderMs += elapsed;
    maxRenderMs = Math.max(maxRenderMs, elapsed);
    lastRenderMs = elapsed;
    if (renderSamples.length < 600) renderSamples.push(elapsed);
    needsRender = false;
    if (animating && !frameHandle && !disposed && !paused) frameHandle = requestAnimationFrame(frame);
  }
  function invalidate() {
    needsRender = true;
    previousFrameTime = performance.now();
    if (!frameHandle && !disposed && !paused) frameHandle = requestAnimationFrame(frame);
  }
  invalidate();

  window.Home3D = {
    attach(value) {
      bridge = value;
      if (lastSnapshot) applySnapshot(lastSnapshot).catch((e) => fail(String(e)));
    },
    snapshot(value) {
      const requestVersion = snapshotVersion + 1;
      applySnapshot(value).catch((e) => {
        const hash = value?.character?.avatarSha256;
        const isLatest = requestVersion === snapshotVersion && !disposed;
        const characterStage = characterFailureVersion === requestVersion;
        if (hash && isLatest && characterStage) {
          send({ action: 'avatarFailed', protocol: 1, sha256: hash, reason: 'parse_or_normalize_failed' });
          loadingBox.style.display = 'none';
          return;
        }
        if (isLatest) fail(String(e));
      });
    },
    select(id) { selectedId = id; updateSelection(); },
    setEditMode(value) { editMode = !!value; updateSelection(); },
    setReduceMotion(value) { motionReduced = !!value; invalidate(); },
    instanceCount() { return instances.size; },
    projectInstance(id) {
      const entry = instances.get(id);
      if (!entry) return null;
      const center = new THREE.Box3().setFromObject(entry.group).getCenter(new THREE.Vector3());
      center.project(camera);
      const rect = renderer.domElement.getBoundingClientRect();
      return { x: rect.left + (center.x + 1) * rect.width / 2, y: rect.top + (1 - center.y) * rect.height / 2 };
    },
    projectGrid(x, y) {
      const point = new THREE.Vector3(x + 0.5, 0.02, y + 0.5).project(camera);
      const rect = renderer.domElement.getBoundingClientRect();
      return { x: rect.left + (point.x + 1) * rect.width / 2, y: rect.top + (1 - point.y) * rect.height / 2 };
    },
    projectCharacter() {
      if (!character) return null;
      const point = new THREE.Vector3(0, 1.1, 0).applyMatrix4(character.group.matrixWorld).project(camera);
      const rect = renderer.domElement.getBoundingClientRect();
      return { x: rect.left + (point.x + 1) * rect.width / 2, y: rect.top + (1 - point.y) * rect.height / 2 };
    },
    debugState() {
      const sorted = [...renderSamples].sort((a, b) => a - b);
      const percentile = (p) => sorted.length ? sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))] : 0;
      return {
        ready: true,
        disposed,
        paused,
        frameHandle,
        instances: instances.size,
        character: character ? {
          appearance: character.appearance,
          avatarHash: character.avatarHash || null,
          capabilities: character.capabilities || null,
          action: character.actionName,
          animations: [...character.actions.keys()],
          skinnedMeshes: (() => { let n = 0; character.group.traverse(x => { if (x.isSkinnedMesh) n++; }); return n; })(),
          position: character.group.position.toArray(),
          target: character.target.toArray(),
          reactionUntil: character.reactionUntil,
        } : null,
        selectedId,
        characterSelected,
        renderCount,
        averageRenderMs: renderCount ? totalRenderMs / renderCount : 0,
        maxRenderMs,
        p95RenderMs: percentile(0.95),
        lastRenderMs,
        framing,
        canvasCount: container.querySelectorAll('canvas').length,
        lastError: window.__lastError || null,
        geometryCount: renderer.info.memory.geometries,
        textureCount: renderer.info.memory.textures,
        materialCount: (() => {
          const materials = new Set();
          scene.traverse((node) => {
            const list = Array.isArray(node.material) ? node.material : node.material ? [node.material] : [];
            for (const material of list) materials.add(material);
          });
          return materials.size;
        })(),
        programCount: renderer.info.programs?.length || 0,
      };
    },
    pause() {
      paused = true;
      if (frameHandle) cancelAnimationFrame(frameHandle);
      frameHandle = 0;
    },
    resume() {
      paused = false;
      invalidate();
      if (lastSnapshot) applySnapshot(lastSnapshot).catch((e) => fail(String(e)));
    },
    destroy() {
      if (disposed) return;
      disposed = true;
      paused = true;
      snapshotVersion++;
      if (frameHandle) cancelAnimationFrame(frameHandle);
      frameHandle = 0;
      window.removeEventListener('resize', resize);
      resizeObserver.disconnect();
      const geometries = new Set();
      const materials = new Set();
      const textures = new Set();
      scene.traverse((node) => {
        if (node.geometry) geometries.add(node.geometry);
        const list = Array.isArray(node.material) ? node.material : node.material ? [node.material] : [];
        for (const material of list) {
          materials.add(material);
          for (const value of Object.values(material)) if (value?.isTexture) textures.add(value);
        }
      });
      geometries.forEach((x) => x.dispose());
      materials.forEach((x) => x.dispose());
      textures.forEach((x) => x.dispose());
      for (const template of models.values()) disposeTemplate(template);
      models.clear();
      instances.clear();
      unloadCharacter(character);
      character = null;
      selection.geometry?.dispose();
      scene.clear();
      renderer.dispose();
      renderer.forceContextLoss();
      renderer.domElement.remove();
    },
  };
  send({ action: 'ready', protocol: 1 });
} catch (e) {
  fail('WebGL 不可用');
}
