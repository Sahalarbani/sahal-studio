// Rig karakter resmi Sahal Studio (Bagian 5) — disalin dari
// kisah-selanjutnya/karakter-tanda-tangan/character.js (C muka user
// wavy-user + P2 hijab dusty pink), tanpa ubah perilaku rig.
// Pustaka adegan: berkas ini disalin di samping tiap adegan seperti
// three.module.js; adegan mengimpor { createCharacter } dari
// ./character.js dan three dari importmap ./three.module.js.
// Karakter tanda tangan C + P2 — rig modular primitif Three.js.
// Badan silinder mengerucut ujung bawah DATAR (bukan kapsul buncit),
// proporsi dewasa muda: kepala ~1/3 tinggi total termasuk rambut/hijab,
// wajah dot eyes + senyum tipis, TANPA blush.
import * as THREE from 'three';

const M = (c, r = .92) => new THREE.MeshStandardMaterial({ color: c, roughness: r, metalness: .02 });
function mesh(geo, mat, x = 0, y = 0, z = 0) {
  const m = new THREE.Mesh(geo, mat);
  m.position.set(x, y, z); m.castShadow = true; m.receiveShadow = true;
  return m;
}

export const PRESETS = {
  c: {
    // muka user: rambut hitam gelombang, alis tebal, mata sleepy, kumis tipis, kulit tan
    skin: 0xdfa678, hair: 0x1c1713, cloth: 0x93b47e, clothDark: 0x7fa06c,
    pants: 0xf1ead6, shoe: 0xf7f3ea, style: 'wavy-user', headphone: true,
  },
  p2: {
    skin: 0xf0bc94, hair: 0x2c1d16, cloth: 0xf3e8d2, clothDark: 0xe6d7ba,
    inner: 0xfaf5ea, pants: 0x9db38a, shoe: 0xf7f3ea, hijab: 0xd99aa4,
  },
};

export function createCharacter(presetName) {
  const p = PRESETS[presetName];
  if (!p) throw new Error('preset tidak dikenal: ' + presetName);
  const skin = M(p.skin, .85), hair = M(p.hair, .95), cloth = M(p.cloth),
    clothDark = M(p.clothDark), pants = M(p.pants), shoe = M(p.shoe, .88),
    dark = M(0x2a2019, .65);

  const root = new THREE.Group();
  const hips = new THREE.Group(); hips.position.y = 1.32; root.add(hips);

  // ---- torso: silinder mengerucut, ujung bawah datar ----
  const torso = mesh(new THREE.CylinderGeometry(.335, .385, .86, 24), cloth, 0, .43, 0);
  torso.scale.set(1, 1, .78); hips.add(torso);
  // bahu membulat tipis di atas torso (bukan perut kapsul)
  const shoulders = mesh(new THREE.SphereGeometry(.335, 24, 16), cloth, 0, .86, 0);
  shoulders.scale.set(1.06, .52, .78); hips.add(shoulders);
  // ban ujung baju datar
  const hem = mesh(new THREE.CylinderGeometry(.39, .39, .09, 24), clothDark, 0, .045, 0);
  hem.scale.set(1, 1, .78); hips.add(hem);

  if (presetName === 'c') {
    // hood di belakang leher + tali hoodie
    const hood = mesh(new THREE.SphereGeometry(.24, 18, 14), clothDark, 0, .88, -.20);
    hood.scale.set(1.15, .8, .8); hips.add(hood);
    for (const s of [-1, 1]) {
      const string = mesh(new THREE.CapsuleGeometry(.016, .13, 4, 8), M(0xe8e2cf), s * .07, .72, .27);
      string.rotation.z = s * .12; hips.add(string);
    }
    // headphone hitam: band torus di leher + dua cup
    const band = mesh(new THREE.TorusGeometry(.235, .022, 10, 28), M(0x232323, .6), 0, .90, .02);
    band.rotation.x = Math.PI / 2 - .35; hips.add(band);
    for (const s of [-1, 1]) {
      const cup = mesh(new THREE.CylinderGeometry(.105, .105, .075, 20), M(0x2b2b2b, .55), s * .21, .80, .20);
      cup.rotation.x = Math.PI / 2 - .25; cup.rotation.z = s * .25; hips.add(cup);
      const pad = mesh(new THREE.CylinderGeometry(.075, .075, .02, 18), M(0x171717, .7), s * .21, .80, .245);
      pad.rotation.x = Math.PI / 2 - .25; pad.rotation.z = s * .25; hips.add(pad);
    }
  }
  if (presetName === 'p2') {
    // cardigan terbuka: panel dalam putih + dua sisi cardigan
    const inner = mesh(new THREE.BoxGeometry(.24, .78, .05), M(p.inner), 0, .44, .235);
    hips.add(inner);
    for (const s of [-1, 1]) {
      const panel = mesh(new THREE.BoxGeometry(.15, .80, .04), cloth, s * .21, .44, .225);
      panel.rotation.y = -s * .35; hips.add(panel);
    }
  }

  // ---- kepala ----
  const headG = new THREE.Group(); headG.position.set(0, 1.02, 0); hips.add(headG);
  headG.add(mesh(new THREE.SphereGeometry(.34, 30, 24), skin, 0, .24, 0));
  // telinga (C saja; P2 tertutup hijab)
  if (!p.hijab) for (const s of [-1, 1])
    headG.add(mesh(new THREE.SphereGeometry(.065, 12, 10), skin, s * .335, .20, 0));

  if (p.style === 'wavy-user') {
    // rahang tegas: tanpa massa tambahan (sambungan bola bikin garis di dagu);
    // ketegasan dari alis tebal + kumis + proporsi kepala saja.
    // rambut hitam gelombang SATU bongkahan mulus disisir naik ke samping
    // (beberapa bola pipih menyatu, bukan keriting, bukan runcing)
    const blobs = [
      // [x, y, z, r, sx, sy, sz, rotZ]
      [0, .47, -.06, .355, 1.03, .82, 1.03, 0],      // massa utama atas-belakang
      [.05, .56, .10, .27, 1.08, .66, .88, -.14],    // poni gelombang disisir ke samping
      [-.17, .62, .06, .19, 1.0, .78, .9, .22],      // gelombang poni kiri naik
      [.02, .66, .05, .20, 1.15, .7, .9, -.08],      // gelombang tengah
      [.20, .60, .05, .18, 1.0, .74, .9, -.28],      // gelombang poni kanan turun
      [-.10, .65, -.03, .26, 1.12, .68, .92, .10],   // volume atas naik
      [.20, .52, .02, .24, 1.0, .72, .95, -.22],     // sisi sapuan
      [-.27, .44, -.06, .20, .72, 1.0, .95, 0],      // sisi kiri pendek
      [.30, .42, -.08, .19, .68, .95, .92, 0],       // sisi kanan pendek
      [0, .40, -.22, .30, 1.02, .92, .72, 0],        // belakang
    ];
    for (const [x, y, z, r, sx, sy, sz, rz] of blobs) {
      const b = mesh(new THREE.SphereGeometry(r, 24, 18), hair, x, y, z);
      b.scale.set(sx, sy, sz); b.rotation.z = rz; headG.add(b);
    }
  }
  if (p.style === 'curly') {
    // rambut keriting: gugus bola coklat di atas + samping kepala
    const curls = [
      [0, .60, -.02, .17], [-.17, .57, .02, .155], [.17, .57, .02, .155],
      [-.30, .47, -.02, .14], [.30, .47, -.02, .14],
      [-.10, .64, -.10, .15], [.11, .63, -.09, .15],
      [-.26, .55, -.16, .14], [.26, .55, -.16, .14], [0, .55, -.24, .15],
      [-.33, .34, -.10, .115], [.33, .34, -.10, .115],
      [-.07, .58, .16, .13], [.09, .57, .15, .125],
    ];
    for (const [x, y, z, r] of curls)
      headG.add(mesh(new THREE.SphereGeometry(r, 16, 12), hair, x, y, z));
  }
  if (p.hijab) {
    const hjMat = M(p.hijab, .95);
    const shell = mesh(new THREE.SphereGeometry(.385, 30, 24), hjMat, 0, .27, -.055);
    shell.scale.set(1, 1.14, 1); headG.add(shell);
    const face = mesh(new THREE.SphereGeometry(.315, 30, 24), skin, 0, .225, .085);
    headG.add(face);
    // inner cap putih tipis di dahi
    const innerCap = mesh(new THREE.SphereGeometry(.325, 24, 16, 0, Math.PI * 2, 0, Math.PI * .30),
      M(0xfaf5ea), 0, .255, .07);
    innerCap.rotation.x = -.55; headG.add(innerCap);
    // drape hijab turun ke dada: silinder mengerucut lembut, tanpa flap kaku
    const drape = mesh(new THREE.CylinderGeometry(.29, .40, .58, 24), hjMat, 0, -.20, .045);
    drape.scale.set(1, 1, .82); headG.add(drape);
    const drapeHem = mesh(new THREE.SphereGeometry(.40, 24, 14), hjMat, 0, -.48, .045);
    drapeHem.scale.set(1, .38, .82); headG.add(drapeHem);
  }

  // ---- wajah 3D: dot eyes, alis, hidung mungil, mulut busur. Tanpa blush. ----
  const FZ = p.hijab ? .085 : 0;
  const userFace = p.style === 'wavy-user';
  const face = {};
  // mata sleepy user: lebih pipih; preset lain tetap dot eyes tegak
  face.baseEye = userFace ? [1.18, .78, .55] : [1, 1.3, .55];
  face.baseBrowY = userFace ? .378 : .385;
  for (const s of [-1, 1]) {
    const eye = mesh(new THREE.SphereGeometry(userFace ? .037 : .034, 14, 12), dark, s * .115, .27, .325 + FZ);
    eye.scale.set(...face.baseEye); eye.castShadow = false; headG.add(eye);
    face[s < 0 ? 'eyeL' : 'eyeR'] = eye;
    // alis tebal user: kapsul lebih gemuk, hampir lurus
    const brow = mesh(new THREE.CapsuleGeometry(userFace ? .018 : .014, userFace ? .08 : .075, 4, 8),
      M(userFace ? 0x241a12 : 0x4a3220, .9), s * .12, userFace ? .378 : .385, .318 + FZ);
    brow.rotation.z = Math.PI / 2; brow.rotation.y = s * .22; brow.castShadow = false;
    headG.add(brow); face[s < 0 ? 'browL' : 'browR'] = brow;
  }
  const nose = mesh(new THREE.SphereGeometry(userFace ? .032 : .026, 10, 8), skin, 0, .185, .34 + FZ);
  if (userFace) nose.scale.set(1.15, .9, .8);
  nose.castShadow = false; headG.add(nose);
  if (userFace) {
    // kumis tipis: dua kapsul pipih miring di atas mulut
    for (const s of [-1, 1]) {
      const mo = mesh(new THREE.CapsuleGeometry(.006, .038, 4, 8), M(0x6e5138, .9), s * .036, .146, .334);
      mo.rotation.z = Math.PI / 2 + s * .28; mo.rotation.y = s * .18;
      mo.scale.set(1, 1, .55); mo.castShadow = false; headG.add(mo);
    }
  }
  const mouth = mesh(new THREE.TorusGeometry(.05, .011, 8, 20, Math.PI), M(0xa06a52, .8), 0, .115, .325 + FZ);
  mouth.rotation.z = Math.PI; mouth.castShadow = false; headG.add(mouth); face.mouth = mouth;

  // ---- lengan: pivot bahu, lengan baju kapsul + tangan bola ----
  function arm(side) {
    const pivot = new THREE.Group(); pivot.position.set(side * .37, .80, 0); hips.add(pivot);
    const sleeve = mesh(new THREE.CapsuleGeometry(.105, .46, 6, 16), cloth, 0, -.30, 0);
    pivot.add(sleeve);
    const cuff = mesh(new THREE.CylinderGeometry(.11, .11, .08, 16), clothDark, 0, -.56, 0);
    pivot.add(cuff);
    pivot.add(mesh(new THREE.SphereGeometry(.085, 14, 12), skin, 0, -.68, .01));
    pivot.rotation.z = side * .10;
    return pivot;
  }
  const armL = arm(-1), armR = arm(1);

  // ---- kaki: paha + betis (pivot lutut) + sepatu kotak membulat ----
  function leg(side) {
    const pivot = new THREE.Group(); pivot.position.set(side * .165, -.02, 0); hips.add(pivot);
    pivot.add(mesh(new THREE.CylinderGeometry(.145, .13, .58, 18), pants, 0, -.29, 0));
    const knee = new THREE.Group(); knee.position.y = -.58; pivot.add(knee);
    knee.add(mesh(new THREE.SphereGeometry(.13, 16, 12), pants, 0, 0, 0)); // sendi lutut menutup celah
    knee.add(mesh(new THREE.CylinderGeometry(.125, .11, .52, 18), pants, 0, -.26, 0));
    const shoeMesh = mesh(new THREE.BoxGeometry(.21, .13, .34), shoe, 0, -.565, .055);
    knee.add(shoeMesh);
    const toe = mesh(new THREE.SphereGeometry(.105, 14, 10), shoe, 0, -.575, .20);
    toe.scale.set(1, .62, 1); knee.add(toe);
    return { pivot, knee };
  }
  const legL = leg(-1), legR = leg(1);

  const rig = { root, hips, headG, armL, armR, legL, legR, face };

  rig.setExpression = (name) => {
    const { eyeL, eyeR, browL, browR, mouth } = face;
    // reset
    for (const e of [eyeL, eyeR]) e.scale.set(...face.baseEye);
    browL.rotation.z = Math.PI / 2; browR.rotation.z = Math.PI / 2;
    browL.position.y = browR.position.y = face.baseBrowY;
    mouth.rotation.z = Math.PI; mouth.position.y = .115; mouth.scale.set(1, 1, 1);
    headG.rotation.set(0, 0, 0);
    if (name === 'sad') {
      browL.rotation.z = Math.PI / 2 + .6; browR.rotation.z = Math.PI / 2 - .6;
      browL.position.y = browR.position.y = .40;
      mouth.rotation.z = 0; mouth.position.y = .065;
      headG.rotation.z = .07; headG.rotation.x = .04;
    } else if (name === 'surprised') {
      for (const e of [eyeL, eyeR]) e.scale.set(face.baseEye[0] * 1.35, Math.max(face.baseEye[1] * 1.6, 1.25), .55);
      browL.position.y = browR.position.y = .43;
      mouth.rotation.z = 0; mouth.scale.set(.45, .45, 1); mouth.position.y = .09;
      headG.rotation.x = -.06;
    }
  };

  rig.setPose = (name, t = 0) => {
    // reset
    hips.position.y = 1.32; hips.rotation.set(0, 0, 0);
    armL.rotation.set(0, 0, -.10); armR.rotation.set(0, 0, .10);
    legL.pivot.rotation.set(0, 0, 0); legR.pivot.rotation.set(0, 0, 0);
    legL.knee.rotation.set(0, 0, 0); legR.knee.rotation.set(0, 0, 0);
    if (name === 'walk') {
      const s = Math.sin(t * Math.PI * 2);
      legL.pivot.rotation.x = s * .55; legR.pivot.rotation.x = -s * .55;
      legL.knee.rotation.x = Math.max(0, -s) * .7; legR.knee.rotation.x = Math.max(0, s) * .7;
      armL.rotation.x = -s * .45; armR.rotation.x = s * .45;
      hips.position.y = 1.32 + Math.abs(Math.cos(t * Math.PI * 2)) * .035;
      hips.rotation.z = s * .045; hips.rotation.y = s * .06;
    } else if (name === 'sit') {
      hips.position.y = .86;
      legL.pivot.rotation.x = legR.pivot.rotation.x = -Math.PI / 2 + .08;
      legL.knee.rotation.x = legR.knee.rotation.x = Math.PI / 2 - .08;
      armL.rotation.x = armR.rotation.x = -.35;
    }
  };

  rig.setExpression('happy');
  rig.setPose('stand');
  return rig;
}
