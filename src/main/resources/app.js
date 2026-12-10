const $ = (selector) => document.querySelector(selector);
const escapeHtml = (value = '') => String(value).replace(/[&<>"']/g, (char) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[char]));
const planNames = { START: 'START', PREMIUM: 'PREMIUM', ROYAL: 'ROYAL' };
let toastTimer;

async function api(path, options = {}) {
  const response = await fetch(`/api/${path}`, {
    ...options,
    headers: { ...(options.body instanceof URLSearchParams ? { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' } : {}), ...options.headers }
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.error || `Ошибка сервера (${response.status})`);
  return data;
}

function toast(message) {
  const element = $('#toast');
  element.textContent = message;
  element.classList.add('visible');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => element.classList.remove('visible'), 3200);
}

function updateConnection(online, message) {
  const state = $('#connection-state');
  state.classList.toggle('online', online);
  state.classList.toggle('offline', !online);
  state.innerHTML = `<span class="open-dot"></span> ${escapeHtml(message)}`;
}

async function loadDashboard() {
  const data = await api('dashboard');
  $('#stat-members').textContent = data.membersTotal;
  $('#stat-active').textContent = data.membersActive;
  $('#stat-trainers').textContent = data.trainersTotal;
  $('#stat-bookings').textContent = data.bookingsWeek;
  updateConnection(true, 'СЕРВЕР И POSTGRESQL ПОДКЛЮЧЕНЫ');
}

async function loadMembers() {
  const params = new URLSearchParams({ q: $('#member-search').value.trim(), status: $('#member-filter').value });
  const members = await api(`members?${params}`);
  const rows = $('#member-rows');
  if (!members.length) {
    rows.innerHTML = '<tr><td colspan="5" class="empty-row">Клиенты не найдены</td></tr>';
    updateMemberOptions([]);
    return;
  }
  rows.innerHTML = members.map((member) => {
    const active = member.status === 'ACTIVE' && member.end_date >= new Date().toISOString().slice(0, 10);
    const date = new Intl.DateTimeFormat('ru-RU', { day: '2-digit', month: 'short', year: 'numeric' }).format(new Date(`${member.end_date}T12:00:00`));
    return `<tr>
      <td><span class="member-name">${escapeHtml(member.name)}</span><small>${escapeHtml(member.email)} · ${escapeHtml(member.phone)}</small></td>
      <td><span class="plan-pill">${escapeHtml(planNames[member.plan] || member.plan)}</span></td>
      <td>${date}</td>
      <td><span class="status-pill ${active ? 'status-active' : 'status-expired'}">${active ? 'АКТИВЕН' : 'ИСТЁК'}</span></td>
      <td><div class="row-actions"><button class="row-action" data-action="status" data-id="${Number(member.id)}">${active ? 'Завершить' : 'Активировать'}</button><button class="row-action row-delete" data-action="delete" data-id="${Number(member.id)}" aria-label="Удалить клиента">×</button></div></td>
    </tr>`;
  }).join('');
  const activeMembers = await api('members?status=ACTIVE');
  updateMemberOptions(activeMembers.filter((member) => member.end_date >= new Date().toISOString().slice(0, 10)));
}

function updateMemberOptions(members) {
  const select = $('#booking-member');
  const current = select.value;
  select.innerHTML = members.length
    ? '<option value="">Выбери клиента</option>' + members.map((member) => `<option value="${Number(member.id)}">${escapeHtml(member.name)} · ${escapeHtml(member.plan)}</option>`).join('')
    : '<option value="">Нет клиентов с активной картой</option>';
  if (members.some((member) => String(member.id) === current)) select.value = current;
}

async function loadTrainers() {
  const trainers = await api('trainers');
  $('#coach-grid').innerHTML = trainers.map((trainer, index) => {
    const initials = trainer.name.split(/\s+/).map((part) => part[0]).slice(0, 2).join('').toUpperCase();
    const icons = ['◈', '◌', '✳', '⌁', '◉'];
    return `<article class="coach-card">
      <div class="coach-art"><span class="coach-initials">FORMA COACH · ${String(index + 1).padStart(2, '0')}</span><span class="coach-silhouette">${icons[index % icons.length]}</span><button class="coach-action" data-trainer="${Number(trainer.id)}" aria-label="Записаться к ${escapeHtml(trainer.name)}">↗</button></div>
      <div class="coach-info"><div><h3>${escapeHtml(trainer.name)}</h3><p>${escapeHtml(trainer.specialty)}</p></div><span class="coach-exp">${escapeHtml(initials)} · ${Number(trainer.experience)} лет</span></div>
    </article>`;
  }).join('') || '<div class="loading-card">Команда клуба пока не добавлена.</div>';
  $('#booking-trainer').innerHTML = '<option value="">Выбери тренера</option>' + trainers.map((trainer) => `<option value="${Number(trainer.id)}">${escapeHtml(trainer.name)} · ${escapeHtml(trainer.specialty)}</option>`).join('');
}

async function loadBookings() {
  const bookings = await api('bookings');
  $('#booking-list').innerHTML = bookings.length ? bookings.map((booking) => {
    const date = new Date(booking.session_at);
    const day = new Intl.DateTimeFormat('ru-RU', { day: '2-digit', month: 'short' }).format(date);
    const time = new Intl.DateTimeFormat('ru-RU', { hour: '2-digit', minute: '2-digit' }).format(date);
    return `<article class="booking-row"><div class="booking-date">${time}<small>${day}</small></div><div class="booking-detail"><strong>${escapeHtml(booking.member_name)}</strong><small>${escapeHtml(booking.trainer_name)} · ${escapeHtml(booking.specialty)}</small>${booking.note ? `<div class="booking-note">${escapeHtml(booking.note)}</div>` : ''}</div></article>`;
  }).join('') : '<div class="empty-row">На ближайшие дни записей пока нет.</div>';
}

async function refreshAll() {
  try {
    await Promise.all([loadDashboard(), loadMembers(), loadTrainers(), loadBookings()]);
  } catch (error) {
    updateConnection(false, 'НЕТ ПОДКЛЮЧЕНИЯ К СЕРВЕРУ');
    toast(error.message);
  }
}

const dialog = $('#member-dialog');
function openMember(plan = 'START') {
  $('#member-plan').value = plan;
  dialog.showModal();
}

$('#open-member').addEventListener('click', () => openMember());
$('#close-member').addEventListener('click', () => dialog.close());
dialog.addEventListener('click', (event) => { if (event.target === dialog) dialog.close(); });
document.querySelectorAll('[data-plan]').forEach((button) => button.addEventListener('click', () => openMember(button.dataset.plan)));

$('#member-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const button = event.currentTarget.querySelector('[type="submit"]');
  button.disabled = true;
  try {
    await api('members', { method: 'POST', body: new URLSearchParams(new FormData(event.currentTarget)) });
    event.currentTarget.reset();
    dialog.close();
    toast('Клиент добавлен в базу PostgreSQL');
    await Promise.all([loadDashboard(), loadMembers()]);
    document.querySelector('#club').scrollIntoView({ behavior: 'smooth' });
  } catch (error) { toast(error.message); }
  finally { button.disabled = false; }
});

$('#member-rows').addEventListener('click', async (event) => {
  const button = event.target.closest('[data-action]');
  if (!button) return;
  const { action, id } = button.dataset;
  try {
    if (action === 'delete') {
      if (!confirm('Удалить клиента? Его будущие записи также будут удалены.')) return;
      await api(`members/${id}`, { method: 'DELETE' });
      toast('Клиент удалён');
    } else {
      await api(`members/${id}/status`, { method: 'POST' });
      toast('Статус абонемента обновлён');
    }
    await Promise.all([loadDashboard(), loadMembers(), loadBookings()]);
  } catch (error) { toast(error.message); }
});

let searchTimer;
$('#member-search').addEventListener('input', () => { clearTimeout(searchTimer); searchTimer = setTimeout(() => loadMembers().catch((error) => toast(error.message)), 220); });
$('#member-filter').addEventListener('change', () => loadMembers().catch((error) => toast(error.message)));

$('#booking-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const button = event.currentTarget.querySelector('[type="submit"]');
  button.disabled = true;
  try {
    await api('bookings', { method: 'POST', body: new URLSearchParams(new FormData(event.currentTarget)) });
    event.currentTarget.reset();
    setDefaultSessionTime();
    toast('Тренировка добавлена в расписание');
    await Promise.all([loadDashboard(), loadBookings()]);
  } catch (error) { toast(error.message); }
  finally { button.disabled = false; }
});

$('#coach-grid').addEventListener('click', (event) => {
  const button = event.target.closest('[data-trainer]');
  if (!button) return;
  $('#booking-trainer').value = button.dataset.trainer;
  document.querySelector('#club').scrollIntoView({ behavior: 'smooth' });
  $('#booking-member').focus({ preventScroll: true });
});

function setDefaultSessionTime() {
  const date = new Date(Date.now() + 60 * 60 * 1000);
  date.setMinutes(Math.ceil(date.getMinutes() / 30) * 30, 0, 0);
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
  $('#session-at').value = local;
  $('#session-at').min = new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}

$('#menu-toggle').addEventListener('click', () => $('.main-nav').classList.toggle('open'));
$('.main-nav').addEventListener('click', (event) => { if (event.target.closest('a')) $('.main-nav').classList.remove('open'); });
setDefaultSessionTime();
refreshAll();
