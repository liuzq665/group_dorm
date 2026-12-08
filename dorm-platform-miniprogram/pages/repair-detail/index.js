const { repairHistoryForDisplay } = require('../../utils/repair-history');
const { request, upload, getSession, showError } = require('../../utils/request');
const { statusText, statusTone, resultText, formatDateTime, orDash, dispatchCandidate } = require('../../utils/format');
const { previewAttachment } = require('../../utils/files');
const { normalizeImage, convertWebpToJpeg } = require('../../utils/image');
const { overlay } = require('../../utils/overlay');

const PURPOSE_LABELS = { FAULT: '故障照片', RESULT: '完工照片', DELAY: '延期现场照片', REWORK: '重修照片' };

function formatDuration(value) {
  const minutes = Math.max(0, Number(value) || 0);
  if (minutes < 60) return `${minutes}分钟`;
  const hours = Math.floor(minutes / 60), rest = minutes % 60;
  return rest ? `${hours}小时${rest}分钟` : `${hours}小时`;
}

const roleLabels = { STUDENT: '学生', REPAIRER: '维修人员', DORM_MANAGER: '宿管', ADMIN: '系统管理员' };

Page({
  data: {
    loading: true,
    id: '',
    role: '',
    roleLabel: '',
    detail: null,
    rows: [],
    delays: [],
    reworkRequests: [],
    resultHistory: [],
    relatedOrders: [],
    latestResult: '',
    reviewForm: null,
    evaluation: null,
    actionBusy: false,
    stars: [1, 2, 3, 4, 5],
    scoreModal: '',
    scoreForm: { score: 5, comment: '' },
    rejectModal: false,
    rejectReason: '',
    reworkModal: false,
    reworkReason: '',
    resultModal: false,
    resultText: '',
    resultFiles: [],
    delayModal: false,
    delayForm: { reason: '', requestedMinutes: '' },
    delayFiles: [],
    dispatchModal: false,
    dispatchCandidates: []
  },
  onLoad(query) {
    this.entryMode = query.mode;
    this.setData({ id: query.id || '' });
  },
  onShow() {
    if(this._previewing){this._previewing=false;this.syncOverlay();return;}
    const role = getSession()?.user?.role;
    if (getApp().requireRole(['STUDENT', 'DORM_MANAGER', 'REPAIRER', 'ADMIN'])) {
      this.setData({ role, roleLabel: roleLabels[role] || role });
      this.load();
    }
    // 从相册/相机选择图片会触发 onHide→onShow，回来时按当前弹层状态恢复 tabBar 隐藏，避免弹层被 tabBar 压住
    this.syncOverlay();
  },
  onHide() {
    // 选择相册图片时页面会短暂隐藏，此时不能清空弹层与已填内容，否则回到页面就像“被刷新”
    if (this._pickingMedia || this._previewing) return;
    // 离开页面时关闭所有弹层，避免返回首页后再进入时残留上一轮的弹层状态
    this.setData({
      scoreModal: '',
      rejectModal: false,
      reworkModal: false,
      resultModal: false,
      delayModal: false,
      reviewForm: null,
      dispatchModal: false,
      dispatchCandidates: []
    });
    overlay(this, false);
  },
  syncOverlay() {
    const d = this.data;
    const open = !!(d.scoreModal || d.rejectModal || d.reworkModal || d.resultModal || d.delayModal || d.dispatchModal || d.reviewForm);
    overlay(this, open);
  },
  async load() {
    this.setData({ loading: true });
    try {
      const detail = await request(`/repair-orders/${this.data.id}`);
      if (!detail) throw new Error('工单不存在');
      const role = this.data.role;
      const status = detail.current_status;
      const statusLabel = statusText(status);
      const files = (detail.files || []).map(file => ({ ...file, purposeLabel: PURPOSE_LABELS[file.purpose] || '' }));
      const history=repairHistoryForDisplay(detail);
      const rounds=history.rounds.map((round,index)=>({
        number:round.number,label:round.label,open:index===history.rounds.length-1,
        sections:Object.entries(round.sections).map(([name,items])=>({name,items}))
      }));
      const previous=(detail.resultHistory||[]).slice(-1)[0];
      const pendingRework=(detail.reworkRequests||[]).find(item=>item.request_status==='PENDING');
      const pendingDelay = (detail.delays || []).find(item => item.current_status === 'PENDING');
      const pendingDelayIds = new Set((detail.delayFiles || []).filter(file => file.request_id === pendingDelay?.request_id).map(file => file.file_id));
      const canHandover = ['ADMIN','DORM_MANAGER'].includes(role) && ['ACCEPTED','DELAYED'].includes(status) && detail.manual_attention && !detail.delay_pending;
      const rows = this.buildRows(detail, role, statusLabel);
      const assigned = role === 'REPAIRER' && String(getSession()?.user?.id) === String(detail.repairer_user_id);
      this.setData({
        detail: {
          ...detail,
          legacyEvidence:history.legacyEvidence,
          statusLabel,
          statusTone: statusTone(status),
          isRepaired: status === 'REPAIRED',
          isConfirmed: status === 'CONFIRMED',
          canEdit: role === 'STUDENT' && ['DRAFT', 'PENDING_EDIT'].includes(status),
          canSubmit: role === 'STUDENT' && ['DRAFT', 'PENDING_EDIT'].includes(status),
          canWithdraw: role === 'STUDENT' && status==='PENDING_REVIEW' && !!pendingRework,
          canCancel: role === 'STUDENT' && !(detail.dispatches||[]).length && !pendingRework && ['DRAFT', 'PENDING_EDIT', 'PENDING_REVIEW', 'PENDING_ASSIGN', 'PENDING_MANUAL'].includes(status),
          canResubmit: role === 'STUDENT' && status === 'CANCELLED',
          canConfirm: role === 'STUDENT' && status === 'REPAIRED',
          canRework: role === 'STUDENT' && status === 'REPAIRED',
          canEvaluate: role === 'STUDENT' && status === 'CONFIRMED',
          canAccept: assigned && status === 'PENDING_ACCEPT' && detail.time_status !== 'OVERDUE',
          canSubmitResult: assigned && ['ACCEPTED', 'DELAYED'].includes(status),
          canDelay: assigned && ['ACCEPTED', 'DELAYED'].includes(status) && !detail.delay_pending,
          canSupplementDelay: assigned && detail.delay_supplement_pending,
          canReview: status === 'PENDING_REVIEW' && (role === 'DORM_MANAGER' || role === 'ADMIN' && detail.review_escalated),
          canRemindManagerReview: role === 'ADMIN' && !detail.review_escalated && (status === 'PENDING_REVIEW' || (detail.delays || []).some(item => item.current_status === 'PENDING')),
          canHandover,
          canDispatch: canHandover || (role === 'DORM_MANAGER' && status === 'PENDING_ASSIGN' && detail.manual_reason === 'DISPATCH_FAILED' && !detail.delay_pending) || (role === 'ADMIN' && !detail.delay_pending && ((status === 'PENDING_ASSIGN' && (Boolean(detail.manual_reason) || detail.assignment_wait_overdue)) || (status === 'PENDING_MANUAL' && Boolean(detail.dispatch_available)))),
          canRecordCoordination: ['DORM_MANAGER', 'ADMIN'].includes(role) && (detail.manual_attention || status === 'PENDING_ASSIGN' && detail.assignment_wait_overdue),
          canRequestAdminDispatch: role === 'DORM_MANAGER' && (detail.manual_attention || status === 'PENDING_ASSIGN' && detail.assignment_wait_overdue),
          canRemindAccept: ['DORM_MANAGER', 'ADMIN'].includes(role) && status === 'PENDING_ACCEPT' && detail.time_status !== 'OVERDUE',
          canDelayReview: ['DORM_MANAGER', 'ADMIN'].includes(role) && (role === 'DORM_MANAGER' || detail.review_escalated) && (detail.delays || []).some(item => item.current_status === 'PENDING'),
          delayExpectedExpired: Boolean(detail.delay_overdue),
          delayApprovalAllowed: Boolean(detail.delay_approval_allowed),
          delaySupplementUsed: !!pendingDelay?.result_id || Number(pendingDelay?.supplement_count || 0) > 0,
          delayManualReason: detail.manual_reason_label || detail.manual_reason || ''
        },
        rows,
        rounds,
        pendingDelayFiles: {files: files.filter(file => pendingDelayIds.has(file.file_id) || pendingDelay && !pendingDelayIds.size && detail.delays.length === 1 && file.purpose === 'DELAY')},
        evaluation: detail.score ? { score: detail.score, comment: orDash(detail.comment) } : null,
        latestWorker: previous?.repairer_name||'暂无记录',
        previousPhotos:{files:previous?.photos||[]},
        requestPhotos:{files:pendingRework?.photos||[]},
        latestResult: previous?.result_text || '暂无历史维修结果',
        pendingRework: pendingRework || null,
        delayReviewDeadline: formatDateTime(detail.deadline_items?.find(item => item.deadline_type === '延期申请审核')?.deadline_at),
        delays: (detail.delays || []).map(row => ({
          ...row,
          title: `${resultText(row.current_status)} · ${orDash(row.reason)}`,
          originalDeadlineLabel: formatDateTime(row.original_deadline),
          createdAtLabel: formatDateTime(row.created_at),
          timeLabel: `申请 ${formatDateTime(row.created_at)} · 预计还需 ${row.requested_minutes == null ? "未记录" : row.requested_minutes+" 分钟"}`
        })),
        reworkRequests: (detail.reworkRequests || []).map(row => ({
          ...row,
          statusLabel: statusText(row.request_status),
          statusTone: statusTone(row.request_status),
          timeLabel: formatDateTime(row.created_at)
        })),
        resultHistory: (detail.resultHistory || []).map(row => ({
          ...row,
          roundLabel: `第 ${row.round_no} 轮`,
          timeLabel: formatDateTime(row.created_at)
        })),
        relatedOrders: (detail.relatedOrders || []).map(row => ({
          ...row,
          statusLabel: statusText(row.current_status),
          statusTone: statusTone(row.current_status),
          timeLabel: formatDateTime(row.created_at)
        }))
      });
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ loading: false }, () => {
        const mode = this.entryMode;
        this.entryMode = '';
        if (mode === 'review' && this.data.detail?.canReview) this.review();
        if (mode === 'delayReview' && this.data.detail?.canDelayReview) wx.pageScrollTo({selector:'#delay-review',duration:0});
      });
    }
  },
  buildRows(detail, role, statusLabel) {
    const rows = [
      { label: '工单编号', value: orDash(detail.order_no) },
      { label: '当前状态', value: orDash(statusLabel) },
      { label: '故障分类', value: orDash(detail.category_name) },
      { label: '维修工种', value: orDash(detail.work_type_name) },
      { label: '报修位置', value: `${orDash(detail.building_name)} ${orDash(detail.room_no)}` },

      { label: '报修时间', value: formatDateTime(detail.created_at) },
      { label: '更新时间', value: formatDateTime(detail.updated_at) }
    ];
    if (role !== 'STUDENT') rows.splice(4, 0, { label: '申请学生', value: orDash(detail.student_name) });
    if (['ACCEPTED','DELAYED'].includes(detail.current_status) && detail.repair_deadline) rows.push({ label: '维修期限', value: formatDateTime(detail.repair_deadline) });
    if (detail.current_status==='PENDING_ACCEPT' && detail.accept_deadline) rows.push({ label: '接单截止', value: formatDateTime(detail.accept_deadline) });
    if (detail.completed_at) rows.push({ label: '完工时间', value: formatDateTime(detail.completed_at) });
    if (detail.confirmed_at) rows.push({label:'确认完成时间',value:formatDateTime(detail.confirmed_at)});
    if (['ACCEPTED','DELAYED','PENDING_ACCEPT'].includes(detail.current_status) && detail.repairer_name) rows.push({label:detail.current_status==='PENDING_ACCEPT'?'受邀维修人员':'当前维修人员',value:detail.repairer_name});
    if (detail.current_status==='PENDING_EDIT' && detail.reject_reason) rows.push({ label: '审核意见', value: orDash(detail.reject_reason) });
    if (detail.manual_attention && detail.manual_reason) rows.push({ label: '派单情况', value: orDash(detail.manual_reason_label || detail.manual_reason) });
    if (detail.current_status === 'PENDING_ASSIGN') {
      rows.push({ label: '候派等待时长', value: formatDuration(detail.assignment_wait_minutes) });
      rows.push({ label: '派单失败次数', value: `${Number(detail.dispatch_failure_count || 0)} 次` });
      rows.push({ label: '人员匹配情况', value: orDash(detail.dispatch_availability) });
      rows.push({ label: '候派提醒间隔', value: `${formatDuration(detail.reminder_repeat_minutes)}，人员未空闲时提醒宿管` });
    }
    return rows;
  },
  /* ------------------------------ 学生操作 ------------------------------ */
  edit() {
    wx.navigateTo({ url: `/pages/repair-form/index?id=${this.data.id}` });
  },
  async submit() {
    const confirmed = await this.modal('提交审核', '提交后进入宿管审核，审核期间不可修改。确定提交吗？');
    if (!confirmed) return;
    await this.run(`/repair-orders/${this.data.id}/submit`, { method: 'POST' }, '已提交审核');
  },
  async cancel() {
    const confirmed = await this.modal('撤销报修', '撤销后工单进入历史记录，确定撤销吗？');
    if (!confirmed) return;
    await this.run(`/repair-orders/${this.data.id}/cancel`, { method: 'POST' }, '已撤销报修');
  },
  resubmit() {
    this.edit();
  },
  openScore(event) {
    const mode = event.currentTarget.dataset.mode || 'confirm';
    this.setData({ scoreModal: mode, scoreForm: { score: 5, comment: '' } });
    overlay(this, true);
  },
  closeScore() {
    this.setData({ scoreModal: '', scoreForm: { score: 5, comment: '' } });
    overlay(this, false);
  },
  setScore(event) {
    this.setData({ 'scoreForm.score': Number(event.currentTarget.dataset.score) });
  },
  scoreComment(event) {
    this.setData({ 'scoreForm.comment': event.detail.value });
  },
  async submitScore() {
    const { scoreModal, scoreForm } = this.data;
    const score = Number(scoreForm.score);
    const comment = scoreForm.comment.trim();
    if (!(score >= 1 && score <= 5)) { wx.showToast({ title: '请选择 1 至 5 分评分', icon: 'none' }); return; }
    if (this.data.actionBusy) return;
    const path = scoreModal === 'evaluate' ? 'evaluation' : 'confirm';
    const title = scoreModal === 'evaluate' ? '提交评价' : '确认维修完成';
    const confirmed = await this.modal(title, `提交 ${score} 分评价并归档工单？文字评价仅学生本人、宿管和系统管理员可查看。`);
    if (!confirmed) return;
    this.setData({ actionBusy: true });
    try {
      await request(`/repair-orders/${this.data.id}/${path}`, { method: 'POST', data: { score, comment } });
      wx.showToast({ title: '评价已提交' });
      this.setData({ scoreModal: '' });
      overlay(this, false);
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ actionBusy: false });
    }
  },
  async withdrawRework() {
    const requestId=this.data.pendingRework?.request_id;
    if(!requestId || this.data.actionBusy || !await this.modal('撤回重申','撤回后可以修改原因和照片，再次提交。'))return;
    this.setData({actionBusy:true});
    try{
      await request(`/repair-orders/${this.data.id}/rework/${requestId}/withdraw`,{method:'POST'});
      await this.load();
      if(this.data.detail.canRework)this.openRework();
    }catch(error){showError(error);}finally{this.setData({actionBusy:false});}
  },
  openRework() {
    const last=this.data.reworkRequests.slice(-1)[0];
    const previous=last && ['WITHDRAWN','REJECTED'].includes(last.request_status)?last:null;
    this.setData({ reworkModal:true, reworkReason:previous?.reason||'', reworkFiles:[...(previous?.photos||[])] });
    overlay(this, true);
  },
  closeRework() {
    this.setData({ reworkModal: false, reworkReason: '' });
    overlay(this, false);
  },
  async chooseReworkPhotos(){
    try{
      const files=this.data.reworkFiles;
      const paths=await this.choosePhotos(Math.min(6,8-files.length));
      this.setData({reworkFiles:[...files,...paths.map((path,index)=>({path,name:'重申现场照片 '+(files.length+index+1)}))]});
    }catch(error){if(!error.errMsg?.includes('cancel'))this.photoError(error);}
  },
  removeReworkPhoto(event){
    this.setData({reworkFiles:this.data.reworkFiles.filter((_,i)=>i!==Number(event.currentTarget.dataset.index))});
  },
  previewLocal(event){
    const path=event.currentTarget.dataset.path;
    if(!path)return;
    this._previewing=true;
    wx.previewImage({urls:[path],fail:()=>{this._previewing=false;}});
  },
  reworkInput(event) {
    this.setData({ reworkReason: event.detail.value });
  },
  async submitRework() {
    const reason = this.data.reworkReason.trim();
    if (!reason) { wx.showToast({ title: '请填写重修原因', icon: 'none' }); return; }
    if (this.data.actionBusy) return;
    this.setData({ actionBusy: true });
    try {
      await request(`/repair-orders/${this.data.id}/rework`, { method: 'POST', data: { reason, fileIds: await Promise.all(this.data.reworkFiles.map(file=>file.file_id||upload(file.path))) } });
      wx.showToast({ title: '重修已提交，沿用原工单' });
      this.setData({ reworkModal: false });
      overlay(this, false);
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ actionBusy: false });
    }
  },
  /* ------------------------------ 维修操作 ------------------------------ */
  async accept() {
    const confirmed = await this.modal('接单确认', '接单后请在维修期限内完成维修并提交结果。确定接单吗？');
    if (!confirmed) return;
    await this.run(`/repair-orders/${this.data.id}/decision`, { method: 'POST', data: { accept: true, reason: '' } }, '已接单');
  },
  openReject() {
    this.setData({ rejectModal: true, rejectReason: '' });
    overlay(this, true);
  },
  closeReject() {
    this.setData({ rejectModal: false, rejectReason: '' });
    overlay(this, false);
  },
  rejectInput(event) {
    this.setData({ rejectReason: event.detail.value });
  },
  async submitReject() {
    const reason = this.data.rejectReason.trim();
    if (!reason) { wx.showToast({ title: '请填写拒单原因', icon: 'none' }); return; }
    const confirmed = await this.modal('拒绝接单', '拒单后工单将重新派单或转人工处理，确定拒单吗？');
    if (!confirmed) return;
    this.setData({ rejectModal: false });
    overlay(this, false);
    await this.run(`/repair-orders/${this.data.id}/decision`, { method: 'POST', data: { accept: false, reason } }, '已提交拒单');
  },
  openResult() {
    this.setData({ resultModal: true, resultText: '', resultFiles: [] });
    overlay(this, true);
  },
  closeResult() {
    this.setData({ resultModal: false, resultText: '', resultFiles: [] });
    overlay(this, false);
  },
  resultInput(event) {
    this.setData({ resultText: event.detail.value });
  },
  async chooseResultPhotos() {
    try {
      const paths = await this.choosePhotos();
      // 兜底：若选图期间弹层被生命周期清掉，重新打开并恢复 tabBar 隐藏
      const base = this.data.resultModal ? this.data.resultFiles : [];
      const added = paths.map((path, index) => ({ path, name: `现场照片${base.length + index + 1}` }));
      this.setData({ resultModal: true, resultFiles: [...base, ...added].slice(0, 6) });
      overlay(this, true);
    } catch (error) {
      if (!error.errMsg?.includes('cancel')) this.photoError(error);
    }
  },
  removeResultPhoto(event) {
    const resultFiles = [...this.data.resultFiles];
    resultFiles.splice(Number(event.currentTarget.dataset.index), 1);
    this.setData({ resultFiles });
  },
  async submitResult() {
    const text = this.data.resultText.trim();
    if (!text) { wx.showToast({ title: '请填写维修处理过程', icon: 'none' }); return; }
    if (!this.data.resultFiles.length) { wx.showToast({ title: '请上传完工现场照片', icon: 'none' }); return; }
    if (this.data.actionBusy) return;
    this.setData({ actionBusy: true });
    wx.showLoading({ title: '正在提交' });
    try {
      const fileIds = await Promise.all(this.data.resultFiles.map(file => upload(typeof file === 'string' ? file : file.path)));
      await request(`/repair-orders/${this.data.id}/result`, { method: 'POST', data: { result: text, fileIds } });
      wx.showToast({ title: '维修结果已提交' });
      this.setData({ resultModal: false });
      overlay(this, false);
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ actionBusy: false });
      wx.hideLoading();
    }
  },
  openDelay() {
    this.setData({ delayModal: true, delayForm: { reason: '', requestedMinutes: '' }, delayFiles: [] });
    overlay(this, true);
  },
  closeDelay() {
    this.setData({ delayModal: false, delayForm: { reason: '', requestedMinutes: '' }, delayFiles: [] });
    overlay(this, false);
  },
  delayInput(event) {
    this.setData({ [`delayForm.${event.currentTarget.dataset.key}`]: event.detail.value });
  },
  async chooseDelayPhotos() {
    try {
      const paths = await this.choosePhotos();
      const base = this.data.delayModal ? this.data.delayFiles : [];
      const added = paths.map((path, index) => ({ path, name: `现场照片${base.length + index + 1}` }));
      this.setData({ delayModal: true, delayFiles: [...base, ...added].slice(0, 6) });
      overlay(this, true);
    } catch (error) {
      if (!error.errMsg?.includes('cancel')) this.photoError(error);
    }
  },
  removeDelayPhoto(event) {
    const delayFiles = [...this.data.delayFiles];
    delayFiles.splice(Number(event.currentTarget.dataset.index), 1);
    this.setData({ delayFiles });
  },
  async submitDelay() {
    const { reason, requestedMinutes } = this.data.delayForm;
    if (!reason.trim()) { wx.showToast({ title: '请填写延期原因', icon: 'none' }); return; }
    const minutes = Number(requestedMinutes);
    if (!Number.isInteger(minutes) || minutes < 1) { wx.showToast({ title: '请输入预计还需要的分钟数', icon: 'none' }); return; }
    if (!this.data.delayFiles.length) { wx.showToast({ title: '请上传维修现场照片', icon: 'none' }); return; }
    if (this.data.actionBusy) return;
    this.setData({ actionBusy: true });
    wx.showLoading({ title: '正在提交' });
    try {
      const fileIds = await Promise.all(this.data.delayFiles.map(file => upload(typeof file === 'string' ? file : file.path)));
      await request(`/repair-orders/${this.data.id}/delay`, {
        method: 'POST',
        data: { reason: reason.trim(), requestedMinutes: minutes, fileIds }
      });
      wx.showToast({ title: '延期申请已提交' });
      this.setData({ delayModal: false });
      overlay(this, false);
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ actionBusy: false });
      wx.hideLoading();
    }
  },
  /* --------------------------- 宿管/管理员操作 --------------------------- */
  async review() {
    if (this.data.actionBusy || this.data.reviewForm) return;
    const detail = this.data.detail;
    try {
      const candidates = await request(`/repair-orders/${this.data.id}/candidates`);
      const rework = this.data.reworkRequests.some(item => item.request_status === 'PENDING');
      const previousWorker = this.data.resultHistory.slice(-1)[0]?.repairer_user_id;
      const workers = [{id: '', label: '进入自动候派'}, ...candidates.map(worker => ({
        id: worker.repairer_user_id,
        label: `${worker.real_name} · 在办 ${worker.active_orders}${worker.max_active_orders ? '/'+worker.max_active_orders : ''} · ${worker.evaluation_count ? `学生评分 ${worker.average_score}（${worker.evaluation_count} 条）` : '暂无评价'}`
      }))];
      const selected = rework && previousWorker ? workers.findIndex(worker => String(worker.id) === String(previousWorker)) : 0;
      this.setData({reviewForm: { requestId:this.data.pendingRework?.request_id, pass: true, choices: ['通过', rework?'驳回重申':'退回修改'], urgent: Boolean(detail.urgent), reason: '', rework, workers, workerIndex: Math.max(0, selected),
        deadline: formatDateTime(detail.deadline_items?.find(item => item.deadline_type === '审核')?.deadline_at) }}, () => overlay(this, true));
    } catch (error) {
      showError(error);
    }
  },
  updateReview(event) {
    const key = event.currentTarget.dataset.key;
    const value = event.detail.value;
    const reviewForm = { ...this.data.reviewForm, [key]: key === 'pass' ? Number(value) === 0 : key === 'workerIndex' ? Number(value) : value };
    this.setData({reviewForm});
  },
  closeReview() {
    this.setData({reviewForm: null}, () => overlay(this, false));
  },
  async submitReview() {
    if (this.data.actionBusy) return;
    const { pass, urgent, reason, rework, workers, workerIndex } = this.data.reviewForm;
    if (!pass && !reason.trim()) {
      wx.showToast({title:'请填写审核原因',icon:'none'});
      return;
    }
    this.setData({actionBusy: true});
    try {
      await request(`/repair-orders/${this.data.id}/review`, { method:'POST', data: {
        pass, urgent, requestId: this.data.reviewForm.requestId, reason:reason.trim(), repairerUserId:pass && (urgent || rework) ? workers[workerIndex].id || null : null
      } });
      this.closeReview();
      wx.showToast({title: pass ? '审核通过' : rework ? '重申已驳回' : '已退回修改'});
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({actionBusy: false});
    }
  },
  async dispatch() {
    if (this.data.actionBusy) return;
    try {
      const candidates = await request(`/repair-orders/${this.data.id}/candidates`);
      if (!candidates.length) {
        if(this.data.detail.canHandover && this.data.role==='DORM_MANAGER'){
          if(await this.modal('本楼栋暂无可接替的维修工','请求管理员协调其他楼栋的维修工接手？')){
            await this.run(`/repair-orders/${this.data.id}/request-admin-dispatch`,{method:'POST'},'已请求管理员协调');
          }
          return;
        }
        if (this.data.role === 'DORM_MANAGER' && this.data.detail.current_status === 'PENDING_ASSIGN' && this.data.detail.manual_reason === 'DISPATCH_FAILED') {
          wx.showModal({ title: '本楼栋暂无可调配维修人员', content: '当前本楼栋没有同时满足工种、在岗和接单容量要求的维修人员。可以等待容量释放后再选择本楼栋维修人员，或请求系统管理员协调。', showCancel: false });
          return;
        }
        wx.showModal({ title: '暂时无法协调调配', content: '当前没有同时满足工种、在岗和接单容量条件的维修人员。暂无空闲人员时等待容量释放；暂无匹配人员时请先调整维修人员负责楼栋或工种，配置保存后系统会自动重新检查候派队列。', showCancel: false });
        return;
      }
      this.setData({ dispatchModal: true, dispatchCandidates: candidates.map(dispatchCandidate) }, () => overlay(this, true));
    } catch (error) {
      showError(error);
    }
  },
  closeDispatch() {
    this.setData({ dispatchModal: false, dispatchCandidates: [] }, () => overlay(this, false));
  },
  async pickCandidate(event) {
    if (this.data.actionBusy) return;
    const repairerUserId = event.currentTarget.dataset.id;
    try {
      this.setData({ actionBusy: true });
      const handover=['ACCEPTED','DELAYED'].includes(this.data.detail.current_status);
      const note=handover?await this.prompt('确认维修交接','请填写与原维修人员确认的交接情况'):'';
      if(handover&&!note)return;
      await request(`/repair-orders/${this.data.id}/dispatch`, { method: 'POST', data: { repairerUserId,note } });
      wx.showToast({ title: '已派单' });
      this.setData({ dispatchModal: false, dispatchCandidates: [] });
      overlay(this, false);
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ actionBusy: false });
    }
  },
  async retry() {
    try {
      await request(`/repair-orders/${this.data.id}/retry`, { method: 'POST' });
      wx.showToast({ title: '已重新自动派单' });
      this.load();
    } catch (error) {
      showError(error);
    }
  },
  async recordCoordination() {
    const note = await this.prompt('记录协调情况', '填写联系维修工、核实人员安排等处理过程');
    if (note === null || !note.trim()) return;
    await this.run(`/repair-orders/${this.data.id}/coordination`, { method: 'POST', data: { note: note.trim() } }, '协调情况已记录');
  },
  async requestAdminDispatch() {
    const confirmed = await this.modal('请求管理员调配', '系统管理员会收到该工单的调配请求，并核查维修人员工种、负责楼栋和在岗范围。');
    if (!confirmed) return;
    await this.run(`/repair-orders/${this.data.id}/request-admin-dispatch`, { method: 'POST' }, '已请求管理员调配');
  },
  async remindManagerReview() {
    await this.run(`/repair-orders/${this.data.id}/remind-manager-review`, { method: 'POST' }, '已提醒宿管审核');
  },
  async remindAccept() {
    await this.run(`/repair-orders/${this.data.id}/remind-accept`, { method: 'POST' }, '已提醒维修工接单');
  },
  async delayReview(event) {
    const decision = event.currentTarget.dataset.decision;
    const pass = decision === 'approve';
    const requestUpdate = decision === 'update';
    const title = requestUpdate ? '要求调整预计时长' : pass ? '批准延期申请' : '不批准延期申请';
    const reason = await this.prompt(title, requestUpdate ? '说明需要调整的原因' : pass ? '审核意见（可留空）' : '请填写处理说明');
    if (reason === null || (!pass && !reason.trim())) return;
    await this.run(`/repair-orders/${this.data.id}/delay-review`, { method: 'POST', data: { pass, requestUpdate, reason: reason.trim() } }, requestUpdate ? '已通知维修工调整时长' : pass ? '延期已批准' : '延期申请未通过');
  },
  async registerCall(event){
    const callId=event.currentTarget.dataset.callId;
    const call=callId && this.data.detail.emergencyCalls.find(item=>String(item.call_id ?? item.callId)===String(callId));
    const title=callId?'编辑紧急来电':'登记紧急来电';
    const receivedAt=await this.prompt(title,'来电时间，例如 2026-12-01 09:30',String(call?.received_at||'').replace('T',' '));
    if(!receivedAt)return;
    const responder=await this.prompt(title,'响应人',call?.responder||'');
    if(!responder)return;
    const situation=await this.prompt(title,'情况与处置',call?.situation||'');
    if(!situation)return;
    const path=`/repair-orders/${this.data.id}/emergency-call`;
    await this.run(callId?`${path}/${callId}`:path,{method:callId?'PUT':'POST',data:{receivedAt,responder,situation}},'来电记录已保存');
  },
  async allowDelayRetry(){
    if(await this.modal('允许再次申请延期','已与维修工核实新情况，并允许再次申请？'))
      await this.run(`/repair-orders/${this.data.id}/delay-retry`,{method:'POST'},'已通知维修工');
  },
  async supplementDelay() {
    const value = await this.prompt('补充延期时长', '请输入批准后预计还需要的工作分钟数');
    if (value === null) return;
    const requestedMinutes = Number(value);
    if (!Number.isInteger(requestedMinutes) || requestedMinutes < 1) { wx.showToast({ title: '请输入大于0的整数分钟数', icon: 'none' }); return; }
    await this.run(`/repair-orders/${this.data.id}/delay-supplement`, { method: 'POST', data: { requestedMinutes } }, '预计时长已补充');
  },
  /* ------------------------------- 公共 ------------------------------- */
  async run(path, options, successTitle) {
    if (this.data.actionBusy) return;
    this.setData({ actionBusy: true });
    try {
      await request(path, options);
      wx.showToast({ title: successTitle });
      await this.load();
    } catch (error) {
      showError(error);
    } finally {
      this.setData({ actionBusy: false });
    }
  },
  modal(title, content) {
    return new Promise(resolve => wx.showModal({ title, content, success: result => resolve(result.confirm) }));
  },
  prompt(title, placeholder, content='') {
    return new Promise(resolve => wx.showModal({
      title,
      editable: true,
      placeholderText: placeholder,
      content,
      success: result => resolve(result.confirm ? result.content || '' : null)
    }));
  },
  choosePhotos(count=6) {
    // 选图期间页面会 onHide/onShow，用标记避免 onHide 清空正在填写的弹层内容
    this._pickingMedia = true;
    return new Promise((resolve, reject) => wx.chooseMedia({
      count,
      mediaType: ['image'],
      sourceType: ['album', 'camera'],
      success: result => {
        this._pickingMedia = false;
        const picked = Array.isArray(result.tempFiles) ? result.tempFiles : [];
        if (!picked.length) { reject(new Error('没有获取到图片，请重新选择')); return; }
        // 与报修/留宿表单保持一致：压缩后再上传，避免相机原图超过后端 5MB 上限
        Promise.all(picked.map(file => normalizeImage(file.tempFilePath, 'repair', path => convertWebpToJpeg(this, path))))
          .then(paths => resolve(paths))
          .catch(reject);
      },
      fail: error => { this._pickingMedia = false; reject(error); }
    }));
  },
  /** 选图/压缩失败需要用户确认，否则照片没选上却以为已上传，提交后两端都看不到附件 */
  photoError(error) {
    wx.showModal({ title: '照片未能加入', content: `${error?.errMsg || error?.message || '图片处理失败'}。请重新选择照片后再提交。`, showCancel: false });
  },
  previewFile(event) {
    previewAttachment(event.currentTarget.dataset.file, getSession().token, active=>{this._previewing=active;});
  },
  toggleRound(event){
    const index=Number(event.currentTarget.dataset.index);
    this.setData({[`rounds[${index}].open`]:!this.data.rounds[index].open});
  },
  copyOrderNo() {
    if (!this.data.detail?.order_no) return;
    wx.setClipboardData({ data: this.data.detail.order_no });
  }
});

