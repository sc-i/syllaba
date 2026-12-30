'use strict';
const states = [
  ['Пример диктовки', 'В субботу поедем к морю…', 'Начать', '00:00'],
  ['Слушаю', 'В субботу поедем к морю…', 'Завершить', '00:02'],
  ['Пауза', 'В субботу поедем к морю…', 'Завершить', '00:02'],
  ['Слушаю', 'В субботу поедем к морю и возьмём термос', 'Завершить', '00:05'],
  ['Проверка', 'В субботу поедем к морю и возьмём термос', 'Результат', '00:05'],
  ['Готово', 'В субботу поедем к морю и возьмём термос.', 'Ещё раз', '00:05']
];
const next = document.querySelector('#demo-button');
const pause = document.querySelector('#pause');
let current = 0;
let resumed = false;
function show(index) {
  current = index;
  if (index <= 1) resumed = false;
  if (index === 3) resumed = true;
  const [status, caption, label, time] = states[index];
  document.querySelector('#status').textContent = status;
  document.querySelector('#sample').textContent = (resumed && index === 2) ? states[3][1] : caption;
  document.querySelector('#time').textContent = (resumed && index === 2) ? states[3][3] : time;
  document.querySelector('.demo').classList.toggle('playing', [1, 3].includes(index));
  next.querySelector('span').textContent = label;

  pause.disabled = index < 1 || index > 3;
  pause.title = index === 2 ? 'Продолжить' : 'Пауза';
  pause.textContent = index === 2 ? '▶' : 'Ⅱ';
  pause.setAttribute('aria-label', pause.title);

}
next.addEventListener('click', () => show([1, 4, 4, 4, 5, 1][current]));
pause.addEventListener('click', () => show(current === 2 ? 3 : 2));
document.querySelector('#reset').addEventListener('click', () => show(0));
show(0);
