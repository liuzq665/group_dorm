const { request, getSession, showError } = require('../../utils/request');
const { formatDateTime, orDash } = require('../../utils/format');

Page({
  data: {
    loading: true, role: '', team: '', sort: 'NET', days: '30', userId: '',
    people: [], entries: [], selectedName: '', isAdmin: false,
    entryRole: 'REPAIRER', targetIndex: 0, targets: [],
    manualEvents: [], eventCode: '', eventLabel: '', eventPoints: -1, eventRule: '',
    referenceLabel: '', reason: '', entryRoleOptions: ['维修工', '宿管']
  },
  onShow() {
    const role = getSession()?.user?.role;
    if (getApp().requireRole(['REPAIRER', 'DORM_MANAGER', 'ADMIN'])) {
      const team = role === 'ADMIN' ? (this.data.team || 'REPAIRER') : role;
      this.setData({ role, team, isAdmin: role === 'ADMIN' });
      this.load();
    }
  },
  async load() {
    this.setData({ loading: true });
    try {
      const query = [`roleCode=${this.data.team}`, `sort=${this.data.sort}`, `days=${this.data.days}`];
      if (this.data.userId) query.push(`userId=${this.data.userId}`);
      const [data, entryData] = await Promise.all([
        request(`/repair-service-scores?${query.join('&')}`),
        this.data.isAdmin ? request(`/repair-service-scores?roleCode=${this.data.entryRole}&sort=NET&days=30`) : Promise.resolve(null)
      ]);
      const people = (data.people || []).map((row, index) => ({
        ...row, rank: index + 1, netLabel: `${row.net_score} 分`,
        earnedLabel: `+${row.earned}`, deductedLabel: `-${row.deducted}`
      }));
      const entries = (data.entries || []).map(row => ({
        ...row, pointsLabel: `${row.points > 0 ? '+' : ''}${row.points} 分`,
        referenceLabel: orDash(row.reference_label), verifierLabel: orDash(row.verifier_name),
        timeLabel: formatDateTime(row.created_at)
      }));
      const selectedName = people.find(row => String(row.user_id) === String(this.data.userId))?.name || '';
      const events = entryData?.manualEvents || [];
      const targets = (entryData?.people || [])
        .map(row => ({ user_id: row.user_id, label: `${row.name} · ${row.scope || '未设置楼栋'}` }));
      const selectedEvent = events.find(row => row.eventCode === this.data.eventCode) || events[0];
      this.setData({ people, entries, selectedName, targets, targetIndex: 0, manualEvents: events,
        eventCode: selectedEvent?.eventCode || '', eventLabel: selectedEvent?.eventType || '',
        eventPoints: selectedEvent?.points ?? -1, eventRule: selectedEvent?.rule || '' });
    } catch (error) { showError(error); }
    finally { this.setData({ loading: false }); }
  },
  chooseTeam(event) {
    this.setData({ team: event.currentTarget.dataset.team, userId: '' });
    this.load();
  },
  chooseSort(event) { this.setData({ sort: event.currentTarget.dataset.sort, userId: '' }); this.load(); },
  chooseDays(event) { this.setData({ days: event.currentTarget.dataset.days, userId: '' }); this.load(); },
  choosePerson(event) { this.setData({ userId: event.currentTarget.dataset.id }); this.load(); },
  showAll() { this.setData({ userId: '' }); this.load(); },
  async loadTargets(event) {
    const entryRole = event.detail.value === '1' ? 'DORM_MANAGER' : 'REPAIRER';
    this.setData({ entryRole, eventCode: '' });
    const data = await request(`/repair-service-scores?roleCode=${entryRole}&sort=NET&days=30`);
    const selectedEvent = data.manualEvents?.[0];
    this.setData({ targets: data.people.map(row => ({ user_id: row.user_id, label: `${row.name} · ${row.scope || '未设置楼栋'}` })), targetIndex: 0,
      manualEvents: data.manualEvents || [], eventCode: selectedEvent?.eventCode || '', eventLabel: selectedEvent?.eventType || '',
      eventPoints: selectedEvent?.points ?? -1, eventRule: selectedEvent?.rule || '' });
  },
  chooseTarget(event) { this.setData({ targetIndex: Number(event.detail.value) }); },
  chooseEvent(event) {
    const selected = this.data.manualEvents[Number(event.detail.value)];
    if (!selected) return;
    this.setData({ eventCode: selected.eventCode, eventLabel: selected.eventType, eventPoints: selected.points, eventRule: selected.rule });
  },
  input(event) { this.setData({ [event.currentTarget.dataset.key]: event.detail.value }); },
  async submitEntry() {
    const target = this.data.targets[this.data.targetIndex];
    const event = this.data.manualEvents.find(row => row.eventCode === this.data.eventCode);
    if (!target || !event || !this.data.referenceLabel.trim() || !this.data.reason.trim()) {
      wx.showToast({ title: '请选择人员和核查事项，并填写工单号及核查依据', icon: 'none' }); return;
    }
    try {
      await request('/repair-service-scores', { method: 'POST', data: {
        roleCode: this.data.entryRole, userId: target.user_id, eventCode: event.eventCode,
        referenceLabel: this.data.referenceLabel.trim(), reason: this.data.reason.trim()
      } });
      this.setData({ referenceLabel: '', reason: '', userId: String(target.user_id) });
      wx.showToast({ title: '积分已登记' });
      this.load();
    } catch (error) { showError(error); }
  }
});
