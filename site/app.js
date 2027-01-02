'use strict';
const languageKey = 'syllaba.site.language';
let locale = /^ru(?:-|$)/i.test(navigator.language) ? 'ru' : 'en';
try {
  const saved = localStorage.getItem(languageKey);
  if (['ru', 'en'].includes(saved)) locale = saved;
} catch { /* Private browsing: keep the current selection in memory. */ }
document.documentElement.lang = locale;

document.addEventListener('DOMContentLoaded', () => {
  const $ = id => document.getElementById(id);
  const words = [...document.querySelectorAll('[data-en]')].map(el => [el, el.textContent]);
  const languages = document.querySelectorAll('[data-lang]');
  const steps = document.querySelectorAll('[data-frame]');
  const slides = {
    ru: {
      steps: ['Диктуйте', 'Замените «шесть»', 'Проверьте фразу'],
      prefix: 'Встретимся в ', before: 'шесть', after: 'семь',
      play: ['Смотреть', 'Продолжить', 'Сначала'], pause: 'Пауза'
    },
    en: {
      steps: ['Dictate', 'Replace “six”', 'Review the sentence'],
      prefix: 'Meet me at ', before: 'six', after: 'seven',
      play: ['Play', 'Resume', 'Replay'], pause: 'Pause'
    }
  };

  // Each thread follows the same pen stroke. Offsets spread the loops
  // at their turns, keeping the endpoints anchored to the baseline.
  const threads = Array.from({length: 49}, (_, i) => {
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    $('threads').append(path);
    return path;
  });
  function trace(phase) {
    const sway = 7 * Math.sin(phase);
    const lift = 8 * Math.cos(phase);
    threads.forEach((path, i) => {
      const t = 2 * i / (threads.length - 1) - 1;
      const twist = 10 * t * t;
      const x = t * 17 + sway;
      const y = t * 14 + lift;
      path.setAttribute('d', `M-8 87
        C24 87 49 ${83 + 6*t} 80 ${71 + 6*t}
        C114 57 ${139 + x} ${29 + y} ${117 + x} ${34 + y}
        C${107 + x} ${33 + y} 58 ${139 + twist} ${91 - x/3} ${129 + y/2}
        C121 119 ${139 + x} ${11 + twist} ${171 + x} ${14 + twist}
        C${197 + x} ${9 + y} ${108 - x} 152 ${143 - x} ${148 - y/2}
        C${178 - x} ${150 + y} ${194 + x} ${35 + y} ${224 + x} ${43 + y}
        C${244 + x} ${51 + y} 165 129 207 ${113 - y/3}
        C230 103 ${242 + x} 66 ${258 + x/2} ${69 + y/2}
        C${269 + x/2} 76 236 ${104 - 4*t} 264 ${95 - 4*t}
        C280 90 278 85 312 85`);
    });
  }

  const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
  let frame = 0, timer = null, animation = null, phase = 0;
  function updateMotion() {
    cancelAnimationFrame(animation);
    if (reducedMotion.matches || timer === null || document.hidden) return;
    let last = performance.now();
    function animate(now) {
      if (now - last >= 1000 / 30) {
        phase += (now - last) * 2 * Math.PI / 4800;
        trace(phase);
        last = now;
      }
      animation = requestAnimationFrame(animate);
    }
    animation = requestAnimationFrame(animate);
  }
  if (reducedMotion.addEventListener) reducedMotion.addEventListener('change', updateMotion);
  else reducedMotion.addListener(updateMotion);
  trace(phase);

  function showPhrase(copy) {
    $('scene').textContent = copy.steps[frame];
    const word = document.createElement('span');
    word.textContent = frame === 0 ? copy.before : copy.after;
    const phrase = $('phrase');
    phrase.textContent = copy.prefix;
    phrase.append(word, '.');
    if (frame === 1) {
      const old = document.createElement('del');
      old.textContent = copy.before;
      old.setAttribute('aria-hidden', 'true');
      word.before(old, ' ');
    }
    $('counter').textContent = `0${frame + 1} / 03`;
  }

  function draw(languageChanged = false) {
    const copy = slides[locale];
    // Pausing should not announce the same sentence again.
    if (languageChanged || $('preview').dataset.step !== String(frame)) showPhrase(copy);
    $('preview').dataset.step = frame;
    $('preview').classList.toggle('playing', timer !== null);
    $('play-label').textContent = timer !== null ? copy.pause : copy.play[frame];
    steps.forEach((button, i) => {
      button.setAttribute('aria-label', copy.steps[i]);
      button.setAttribute('aria-pressed', i === frame);
    });
    updateMotion();
  }
  function stop(at) {
    clearInterval(timer); timer = null; frame = at; draw();
  }
  $('play').onclick = () => {
    if (timer) return stop(frame);
    if (frame === 2) frame = 0;
    timer = setInterval(() => { if (frame === 1) stop(2); else { frame++; draw(); } }, 2700);
    draw();
  };
  $('next').onclick = () => stop((frame + 1) % 3);
  steps.forEach((b, i) => { b.onclick = () => stop(i); });
  document.addEventListener('visibilitychange', () => { if (document.hidden) stop(frame); });
  const ruTitle = document.title, description = document.querySelector('meta[name=description]');
  const ruDescription = description.content;
  function translate(lang) {
    locale = lang;
    document.documentElement.lang = lang;
    document.title = lang === 'ru' ? ruTitle : 'Syllaba — offline dictation';
    description.content = lang === 'ru' ? ruDescription : 'Dictate on Android or transcribe files on your computer. Audio stays on your device.';
    words.forEach(([el, ru]) => { el.textContent = lang === 'ru' ? ru : el.dataset.en; });
    languages.forEach(b => b.setAttribute('aria-pressed', b.dataset.lang === lang));
    // Reserve room for longer captions so controls stay under the pointer.
    const copy = slides[locale];
    $('phrase').parentElement.dataset.size = copy.prefix + copy.before + ' ' + copy.after + '.';
    $('scene').parentElement.dataset.size = '✓ ' + copy.steps[2];
    $('play-label').parentElement.dataset.size = copy.play[1];
    const names = Intl.DisplayNames && new Intl.DisplayNames(lang, {type: 'language'});
    $('packs').textContent = $('packs').dataset.codes.split(',').map(c => names ? names.of(c) : c.toUpperCase()).sort(new Intl.Collator(lang).compare).join(', ');
    draw(true);
  }
  languages.forEach(b => { b.onclick = () => {
    translate(b.dataset.lang);
    try { localStorage.setItem(languageKey, locale); } catch { /* optional */ }
  }; });
  translate(locale);
  function openSection() {
    if (location.hash === '#languages') $('languages').open = true;
  }
  openSection();
  window.addEventListener('hashchange', openSection);
});
