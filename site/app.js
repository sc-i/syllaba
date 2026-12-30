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
    ru: [['Диктуйте', 'Встретимся у фонтана…'], ['Проверьте текст', 'Встретимся у фонтана в шесть.'], ['Готово для вставки', 'Встретимся у фонтана в шесть!']],
    en: [['Dictate', 'Meet me by the fountain…'], ['Review the text', 'Meet me by the fountain at six.'], ['Ready to paste', 'Meet me by the fountain at six!']]
  };
  let frame = 0, timer = null;
  const bars = Array.from({length: 70}, (_, i) => {
    const bar = document.createElementNS('http://www.w3.org/2000/svg', 'line');
    bar.setAttribute('x1', 3 + i * 6);
    bar.setAttribute('x2', 3 + i * 6);
    $('bars').append(bar);
    return bar;
  });
  function draw() {
    const [label, text] = slides[locale][frame];
    $('preview').dataset.step = frame;
    $('preview').classList.toggle('playing', timer !== null);
    $('scene').textContent = label;
    $('phrase').textContent = text;
    $('counter').textContent = `0${frame + 1} / 03`;
    $('play').textContent = timer ? (locale === 'ru' ? 'Пауза' : 'Pause') :
      (locale === 'ru' ? ['Смотреть', 'Продолжить', 'Сначала'] : ['Play', 'Resume', 'Replay'])[frame];
    steps.forEach((button, i) => {
      button.setAttribute('aria-label', slides[locale][i][0]);
      button.setAttribute('aria-pressed', i === frame);
    });
    bars.forEach((bar, i) => {
      const x = i / bars.length;
      const h = frame === 2 ? 1 : 2 + 38 * Math.pow(Math.sin(Math.PI * x * 3), 2) *
        (0.25 + 0.75 * Math.abs(Math.sin(i * 5.41))) * (frame ? 0.44 : 1);
      bar.setAttribute('y1', 43 - h);
      bar.setAttribute('y2', 43 + h);
    });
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
    const names = Intl.DisplayNames && new Intl.DisplayNames(lang, {type: 'language'});
    $('packs').textContent = $('packs').dataset.codes.split(',').map(c => names ? names.of(c) : c.toUpperCase()).sort(new Intl.Collator(lang).compare).join(', ');
    draw();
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
