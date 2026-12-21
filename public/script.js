// =====================================================================
//  Student ID Benefits Management System - Frontend Controller
// =====================================================================

let apiBasePromise = null;
function detectApiBase() {
    if (!apiBasePromise) {
        apiBasePromise = (async () => {
            if (location.protocol !== 'file:') {
                try {
                    const r = await fetch('/api/health');
                    const type = r.headers.get('content-type') || '';
                    if (type.includes('json')) return '';
                } catch (e) { /* fall through */ }
            }
            return 'http://localhost:8080';
        })();
    }
    return apiBasePromise;
}

const TOKEN_KEY = 'sibms_token';
const USER_KEY = 'sibms_user';

// ---------------------------------------------------------------- helpers
function esc(value) {
    return String(value ?? '').replace(/[&<>"']/g, c => (
        { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

function getToken() { return localStorage.getItem(TOKEN_KEY); }
function getUser() {
    try {
        return JSON.parse(localStorage.getItem(USER_KEY));
    } catch (e) {
        return null;
    }
}
function saveSession(token, user) {
    localStorage.setItem(TOKEN_KEY, token);
    localStorage.setItem(USER_KEY, JSON.stringify(user));
}
function clearSession() {
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(USER_KEY);
}

function loginPageFor(role) {
    return (role === 'coordinator' || role === 'admin') ? 'admin-login.html' : 'student-login.html';
}
function dashboardFor(role) {
    return (role === 'coordinator' || role === 'admin') ? 'admin-dashboard.html' : 'student-dashboard.html';
}

class ApiError extends Error {
    constructor(status, message) { super(message); this.status = status; }
}

async function api(path, { method = 'GET', body } = {}) {
    const headers = { 'Content-Type': 'application/json' };
    const token = getToken();
    if (token) headers['Authorization'] = 'Bearer ' + token;

    let res;
    try {
        const base = await detectApiBase();
        res = await fetch(base + '/api' + path, {
            method, headers, body: body === undefined ? undefined : JSON.stringify(body)
        });
    } catch (e) {
        throw new ApiError(0, 'Cannot reach server. Start the Java backend (run.bat) and keep the window open, wait for "Server started", then open http://localhost:8080');
    }
    let data = null;
    try { data = await res.json(); } catch (e) { /* no JSON */ }

    if (res.status === 401 && path !== '/login') {
        const role = document.body.dataset.role;
        clearSession();
        if (role) location.href = loginPageFor(role);
        throw new ApiError(401, (data && data.error) || 'Session expired. Please log in again.');
    }
    if (!res.ok) throw new ApiError(res.status, (data && data.error) || ('Request failed (' + res.status + ')'));
    return data;
}

function toast(message, kind = 'error') {
    let el = document.getElementById('toast');
    if (!el) {
        el = document.createElement('div');
        el.id = 'toast';
        document.body.appendChild(el);
    }
    el.textContent = message;
    el.className = 'toast show toast-' + kind;
    clearTimeout(toast._t);
    toast._t = setTimeout(() => { el.className = 'toast'; }, kind === 'error' ? 6000 : 4000);
}

function formatMoney(n) {
    return '₹' + Number(n || 0).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

function badgeClassFor(status) {
    switch (String(status || '').toLowerCase()) {
        case 'active': return 'badge-green';
        case 'redeemed': return 'badge-blue';
        case 'expired': return 'badge-danger';
        case 'suspended': return 'badge-warning';
        case 'cancelled': return 'badge-gray';
        default: return 'badge-gray';
    }
}

// ---------------------------------------------------------------- authentication
async function handleLogin(e, role) {
    e.preventDefault();
    const idEl = document.getElementById(role === 'student' ? 'student-id' : 'admin-id');
    const passEl = document.getElementById(role === 'student' ? 'student-pass' : 'admin-pass');
    const errEl = document.getElementById('login-error');
    const btn = e.target.querySelector('button[type="submit"]');
    if (errEl) errEl.hidden = true;
    btn.disabled = true;
    try {
        const data = await api('/login', {
            method: 'POST',
            body: { role, username: idEl.value.trim(), password: passEl.value }
        });
        saveSession(data.token, data.user);
        location.href = dashboardFor(data.user.role);
    } catch (err) {
        if (errEl) {
            errEl.textContent = err.message;
            errEl.hidden = false;
        } else {
            toast(err.message, 'error');
        }
        btn.disabled = false;
    }
}

async function handleRegister(e) {
    e.preventDefault();
    const pass = document.getElementById('reg-pass').value;
    const pass2 = document.getElementById('reg-pass2').value;
    const errEl = document.getElementById('login-error');
    if (pass !== pass2) {
        errEl.textContent = 'Passwords do not match.';
        errEl.hidden = false;
        return;
    }
    const btn = e.target.querySelector('button[type="submit"]');
    errEl.hidden = true;
    btn.disabled = true;
    try {
        const data = await api('/register', {
            method: 'POST',
            body: {
                fullName: document.getElementById('reg-name').value.trim(),
                username: document.getElementById('reg-id').value.trim(),
                department: document.getElementById('reg-dept').value.trim(),
                email: document.getElementById('reg-email').value.trim(),
                password: pass
            }
        });
        saveSession(data.token, data.user);
        location.href = 'student-dashboard.html';
    } catch (err) {
        errEl.textContent = err.message;
        errEl.hidden = false;
        btn.disabled = false;
    }
}

async function handleForgotPassword(e) {
    e.preventDefault();
    const errEl = document.getElementById('login-error');
    const okEl = document.getElementById('login-success');
    const pass = document.getElementById('fp-pass').value;
    const pass2 = document.getElementById('fp-pass2').value;
    if (pass !== pass2) {
        errEl.textContent = 'New passwords do not match.';
        errEl.hidden = false;
        if (okEl) okEl.hidden = true;
        return;
    }
    const btn = e.target.querySelector('button[type="submit"]');
    errEl.hidden = true;
    if (okEl) okEl.hidden = true;
    btn.disabled = true;
    try {
        const res = await api('/forgot-password', {
            method: 'POST',
            body: {
                username: document.getElementById('fp-id').value.trim(),
                email: document.getElementById('fp-email').value.trim(),
                newPassword: pass
            }
        });
        if (okEl) {
            okEl.textContent = res.message || 'Password reset successful! You can now sign in.';
            okEl.hidden = false;
        }
        e.target.reset();
    } catch (err) {
        errEl.textContent = err.message;
        errEl.hidden = false;
    } finally {
        btn.disabled = false;
    }
}

async function logout(e) {
    if (e) e.preventDefault();
    try {
        await api('/logout', { method: 'POST' });
    } catch (ignore) {}
    clearSession();
    location.href = 'index.html';
}

// ---------------------------------------------------------------- student dashboard
async function loadStudentDashboard() {
    try {
        const data = await api('/student/dashboard');
        const user = getUser() || {};
        const greeting = document.getElementById('student-greeting');
        if (greeting) {
            greeting.textContent = 'Hello, ' + (data.card.fullName || user.fullName || 'Student') + ' 👋';
        }

        // Fill Digital Student ID Card
        const cardName = document.getElementById('id-card-fullname');
        const cardId = document.getElementById('id-card-number');
        const cardDept = document.getElementById('id-card-dept');
        const cardExp = document.getElementById('id-card-expiry');
        const cardStatus = document.getElementById('id-card-status');
        const cardBarcode = document.getElementById('id-card-barcode-text');

        if (cardName) cardName.textContent = data.card.fullName || 'Student Name';
        if (cardId) cardId.textContent = 'ID: ' + (data.card.studentId || 'STU-0000');
        if (cardDept) cardDept.textContent = data.card.department || 'General Studies';
        if (cardExp) cardExp.textContent = data.card.cardExpiry ? data.card.cardExpiry : '1 Year';
        if (cardBarcode) cardBarcode.textContent = '*' + (data.card.studentId || 'STUDENT').toUpperCase() + '*';

        if (cardStatus) {
            const st = data.card.cardStatus || 'active';
            cardStatus.textContent = st.toUpperCase();
            cardStatus.className = 'badge ' + badgeClassFor(st);
        }

        // Fill Stats
        const statActive = document.getElementById('stat-active-claims');
        const statSavings = document.getElementById('stat-savings');
        const statAvailable = document.getElementById('stat-available-perks');

        if (statActive) statActive.textContent = data.activeClaimsCount;
        if (statSavings) statSavings.textContent = formatMoney(data.totalSavings);
        if (statAvailable) statAvailable.textContent = data.availablePerksCount;

        // Fill Claims Table
        const tbody = document.getElementById('student-claims-body');
        if (tbody) {
            if (!data.claims || data.claims.length === 0) {
                tbody.innerHTML = '<tr><td colspan="6" style="text-align:center; padding: 2.5rem; color: var(--text-secondary);">'
                    + 'You have not claimed any benefits yet. <br><a href="benefits.html" class="btn btn-blue" style="margin-top:1rem;">Explore Available Perks &rarr;</a></td></tr>';
            } else {
                tbody.innerHTML = data.claims.map(c => `
                    <tr>
                        <td>
                            <strong>${esc(c.title)}</strong><br>
                            <span class="text-sm text-muted">${esc(c.provider)}</span>
                        </td>
                        <td><span class="badge badge-purple">${esc(c.category)}</span></td>
                        <td><strong style="color: var(--primary-green);">${esc(c.discountValue)}</strong></td>
                        <td>
                            <code style="background:#f1f5f9; padding:0.25rem 0.5rem; border-radius:4px; font-weight:700;">${esc(c.voucherCode)}</code>
                        </td>
                        <td><span class="badge ${badgeClassFor(c.status)}">${esc(c.status)}</span></td>
                        <td style="text-align: right; white-space: nowrap;">
                            <button class="btn btn-outline" style="padding:0.4rem 0.8rem; font-size:0.85rem;"
                                onclick='openVoucherModal(${JSON.stringify(c).replace(/'/g, "&apos;")})'>
                                View Pass
                            </button>
                            ${c.status === 'active' ? `
                                <button class="btn btn-red" style="padding:0.4rem 0.8rem; font-size:0.85rem; margin-left:0.5rem;"
                                    onclick="cancelClaim(${c.id})">
                                    Cancel
                                </button>
                            ` : ''}
                        </td>
                    </tr>
                `).join('');
            }
        }
    } catch (err) {
        toast(err.message, 'error');
    }
}

// ---------------------------------------------------------------- voucher pass modal
function openVoucherModal(claim) {
    const modal = document.getElementById('voucher-modal');
    if (!modal) return;
    document.getElementById('vm-title').textContent = claim.title;
    document.getElementById('vm-provider').textContent = claim.provider;
    document.getElementById('vm-code').textContent = claim.voucherCode;
    document.getElementById('vm-discount').textContent = claim.discountValue;
    document.getElementById('vm-terms').textContent = claim.terms || 'Requires valid University Student ID';
    document.getElementById('vm-status').textContent = claim.status.toUpperCase();
    document.getElementById('vm-status').className = 'badge ' + badgeClassFor(claim.status);

    modal.classList.add('show');
}

function closeVoucherModal() {
    const modal = document.getElementById('voucher-modal');
    if (modal) modal.classList.remove('show');
}

function copyVoucherCode() {
    const code = document.getElementById('vm-code').textContent;
    navigator.clipboard.writeText(code).then(() => {
        toast('Voucher code copied to clipboard!', 'success');
    }).catch(() => {
        toast('Copied: ' + code, 'success');
    });
}

async function cancelClaim(claimId) {
    if (!confirm('Are you sure you want to cancel this benefit voucher?')) return;
    try {
        await api('/student/claims/' + claimId + '/cancel', { method: 'POST' });
        toast('Benefit voucher cancelled.', 'success');
        loadStudentDashboard();
    } catch (err) {
        toast(err.message, 'error');
    }
}

// ---------------------------------------------------------------- benefits catalog
let currentCategory = 'all';

async function loadBenefits(query = '', category = 'all') {
    currentCategory = category;
    const grid = document.getElementById('benefits-grid');
    if (!grid) return;
    grid.innerHTML = '<div style="grid-column: 1/-1; text-align: center; padding: 3rem; color: var(--text-secondary);">Loading benefits catalog...</div>';

    try {
        let url = '/benefits?q=' + encodeURIComponent(query);
        if (category && category !== 'all') url += '&category=' + encodeURIComponent(category);
        const data = await api(url);

        if (!data.benefits || data.benefits.length === 0) {
            grid.innerHTML = '<div style="grid-column: 1/-1; text-align: center; padding: 3rem; color: var(--text-secondary);">'
                + '<h3>No perks found matching your filter</h3><p class="text-sm">Try searching for another keyword or selecting All categories.</p></div>';
            return;
        }

        grid.innerHTML = data.benefits.map(b => `
            <div class="benefit-card">
                <div class="benefit-header">
                    <span class="benefit-provider">${esc(b.provider)}</span>
                    <span class="badge badge-purple">${esc(b.category)}</span>
                </div>
                <h3 class="benefit-title">${esc(b.title)}</h3>
                <div>
                    <span class="benefit-discount">${esc(b.discountValue)}</span>
                    ${b.estimatedSavings > 0 ? `<span class="text-sm text-muted" style="margin-left:0.5rem;">Save ~${formatMoney(b.estimatedSavings)}</span>` : ''}
                </div>
                <p class="benefit-desc">${esc(b.description)}</p>
                <div class="benefit-terms"><strong>Terms:</strong> ${esc(b.terms)}</div>
                <button class="btn btn-blue" style="width: 100%;" onclick="claimBenefit(${b.id})">
                    Claim Perk with Student ID
                </button>
            </div>
        `).join('');
    } catch (err) {
        grid.innerHTML = `<div style="grid-column: 1/-1; color: var(--danger); text-align: center; padding: 2rem;">${esc(err.message)}</div>`;
    }
}

function filterCategory(cat, pillEl) {
    document.querySelectorAll('.cat-pill').forEach(p => p.classList.remove('active'));
    if (pillEl) pillEl.classList.add('active');
    const searchVal = document.getElementById('benefits-search') ? document.getElementById('benefits-search').value : '';
    loadBenefits(searchVal, cat);
}

async function claimBenefit(benefitId) {
    const token = getToken();
    if (!token) {
        toast('Please log in with your Student ID to claim perks.', 'error');
        setTimeout(() => { location.href = 'student-login.html'; }, 1500);
        return;
    }

    try {
        const res = await api('/benefits/' + benefitId + '/claim', { method: 'POST' });
        toast(res.message || 'Perk claimed successfully!', 'success');
        if (res.claim) {
            openVoucherModal({
                title: res.claim.title,
                provider: res.claim.provider,
                voucherCode: res.claim.voucherCode,
                discountValue: res.claim.discountValue,
                terms: 'Present voucher code and active Student ID',
                status: 'active'
            });
        }
    } catch (err) {
        toast(err.message, 'error');
    }
}

// ---------------------------------------------------------------- admin dashboard
async function loadAdminDashboard() {
    try {
        const stats = await api('/admin/stats');
        document.getElementById('total-benefits-count').textContent = stats.totalBenefits;
        document.getElementById('active-cards-count').textContent = stats.activeCards;
        document.getElementById('total-claims-count').textContent = stats.totalClaims;
        document.getElementById('total-savings-sum').textContent = formatMoney(stats.totalSavings);

        // System Alerts
        const alertsEl = document.getElementById('admin-alerts-body');
        if (alertsEl) {
            if (!stats.alerts || stats.alerts.length === 0) {
                alertsEl.innerHTML = '<div style="padding: 1.25rem 1.5rem; color: #065f46; background: #ecfdf5; border-radius: 8px;">'
                    + '✅ All student ID cards are current and benefits are running normally.</div>';
            } else {
                alertsEl.innerHTML = stats.alerts.map(a => `
                    <div style="padding: 1rem 1.5rem; margin-bottom: 0.5rem; border-radius: 8px; font-size: 0.9rem;
                        background: ${a.type === 'danger' ? '#fef2f2' : a.type === 'warning' ? '#fffbeb' : '#eff6ff'};
                        border: 1px solid ${a.type === 'danger' ? '#fee2e2' : a.type === 'warning' ? '#fef3c7' : '#dbeafe'};
                        color: ${a.type === 'danger' ? '#991b1b' : a.type === 'warning' ? '#92400e' : '#1e40af'};">
                        ${esc(a.message)}
                    </div>
                `).join('');
            }
        }

        loadAdminBenefits();
        loadAdminMembers();
        loadAdminClaims();
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function loadAdminBenefits(query = '') {
    try {
        const data = await api('/benefits?q=' + encodeURIComponent(query));
        const tbody = document.getElementById('admin-benefits-body');
        if (!tbody) return;

        if (!data.benefits || data.benefits.length === 0) {
            tbody.innerHTML = '<tr><td colspan="7" style="text-align:center; padding: 2rem; color: var(--text-secondary);">No benefits found.</td></tr>';
            return;
        }

        tbody.innerHTML = data.benefits.map(b => `
            <tr>
                <td><strong>#${b.id}</strong></td>
                <td>
                    <strong>${esc(b.title)}</strong><br>
                    <span class="text-sm text-muted">${esc(b.description || '')}</span>
                </td>
                <td>${esc(b.provider)}</td>
                <td><span class="badge badge-purple">${esc(b.category)}</span></td>
                <td><strong style="color: var(--primary-green);">${esc(b.discountValue)}</strong></td>
                <td><span class="badge ${badgeClassFor(b.status)}">${esc(b.status)}</span></td>
                <td style="text-align: right; white-space: nowrap;">
                    <button class="btn btn-outline" style="padding: 0.35rem 0.75rem; font-size: 0.85rem;"
                        onclick='openEditBenefitModal(${JSON.stringify(b).replace(/'/g, "&apos;")})'>
                        Edit
                    </button>
                    <button class="btn btn-red" style="padding: 0.35rem 0.75rem; font-size: 0.85rem; margin-left: 0.4rem;"
                        onclick="deleteBenefit(${b.id})">
                        Delete
                    </button>
                </td>
            </tr>
        `).join('');
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function loadAdminMembers(query = '') {
    try {
        const data = await api('/members?q=' + encodeURIComponent(query));
        const tbody = document.getElementById('admin-members-body');
        if (!tbody) return;

        if (!data.members || data.members.length === 0) {
            tbody.innerHTML = '<tr><td colspan="7" style="text-align:center; padding: 2rem; color: var(--text-secondary);">No student records found.</td></tr>';
            return;
        }

        tbody.innerHTML = data.members.map(m => `
            <tr>
                <td><code style="font-weight:700; background:#f1f5f9; padding:0.25rem 0.5rem; border-radius:4px;">${esc(m.username)}</code></td>
                <td><strong>${esc(m.fullName)}</strong></td>
                <td>${esc(m.department)}</td>
                <td>${esc(m.email)}</td>
                <td><span class="badge ${badgeClassFor(m.cardStatus)}">${esc(m.cardStatus)}</span></td>
                <td><span class="text-sm">${esc(m.cardExpiry || 'N/A')}</span></td>
                <td style="text-align: right; white-space: nowrap;">
                    <button class="btn btn-outline" style="padding: 0.35rem 0.75rem; font-size: 0.85rem;"
                        onclick="renewCard(${m.id})">
                        Renew ID
                    </button>
                    <button class="btn btn-outline" style="padding: 0.35rem 0.75rem; font-size: 0.85rem; margin-left:0.4rem;"
                        onclick='openEditMemberModal(${JSON.stringify(m).replace(/'/g, "&apos;")})'>
                        Edit
                    </button>
                    <button class="btn btn-red" style="padding: 0.35rem 0.75rem; font-size: 0.85rem; margin-left:0.4rem;"
                        onclick="deleteMember(${m.id})">
                        Delete
                    </button>
                </td>
            </tr>
        `).join('');
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function loadAdminClaims(query = '', status = 'all') {
    try {
        let url = '/claims?q=' + encodeURIComponent(query);
        if (status && status !== 'all') url += '&status=' + encodeURIComponent(status);
        const data = await api(url);
        const tbody = document.getElementById('admin-claims-body');
        if (!tbody) return;

        if (!data.claims || data.claims.length === 0) {
            tbody.innerHTML = '<tr><td colspan="7" style="text-align:center; padding: 2rem; color: var(--text-secondary);">No redemptions or claims found.</td></tr>';
            return;
        }

        tbody.innerHTML = data.claims.map(c => `
            <tr>
                <td><code style="font-weight:700; background:#f1f5f9; padding:0.25rem 0.5rem; border-radius:4px;">${esc(c.voucherCode)}</code></td>
                <td>
                    <strong>${esc(c.studentName)}</strong><br>
                    <span class="text-sm text-muted">${esc(c.studentId)} • ${esc(c.department)}</span>
                </td>
                <td>${esc(c.benefitTitle)}</td>
                <td><strong style="color: var(--primary-green);">${esc(c.discountValue)}</strong></td>
                <td><span class="text-sm">${esc(c.claimedAt.split('.')[0])}</span></td>
                <td><span class="badge ${badgeClassFor(c.status)}">${esc(c.status)}</span></td>
                <td style="text-align: right; white-space: nowrap;">
                    ${c.status === 'active' ? `
                        <button class="btn btn-green" style="padding: 0.35rem 0.75rem; font-size: 0.85rem;"
                            onclick="redeemVoucherDirect('${esc(c.voucherCode)}')">
                            Verify & Redeem
                        </button>
                    ` : `<span class="text-sm text-muted">Completed</span>`}
                </td>
            </tr>
        `).join('');
    } catch (err) {
        toast(err.message, 'error');
    }
}

// Quick voucher redemption
async function handleQuickRedeem(e) {
    e.preventDefault();
    const codeInput = document.getElementById('quick-redeem-code');
    const code = codeInput.value.trim();
    if (!code) return;

    try {
        const res = await api('/claims/redeem', {
            method: 'POST',
            body: { voucherCode: code }
        });
        toast(res.message || 'Voucher verified and redeemed!', 'success');
        codeInput.value = '';
        loadAdminDashboard();
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function redeemVoucherDirect(code) {
    if (!confirm('Confirm redemption of voucher ' + code + '?')) return;
    try {
        const res = await api('/claims/redeem', {
            method: 'POST',
            body: { voucherCode: code }
        });
        toast(res.message || 'Voucher redeemed!', 'success');
        loadAdminDashboard();
    } catch (err) {
        toast(err.message, 'error');
    }
}

// Benefit Modals
let editingBenefitId = null;

function openAddBenefitModal() {
    editingBenefitId = null;
    document.getElementById('benefit-modal-title').textContent = 'Add New Benefit';
    document.getElementById('b-title').value = '';
    document.getElementById('b-provider').value = '';
    document.getElementById('b-category').value = 'Dining';
    document.getElementById('b-discount').value = '';
    document.getElementById('b-savings').value = '0';
    document.getElementById('b-desc').value = '';
    document.getElementById('b-terms').value = 'Requires valid University Student ID';
    document.getElementById('b-status-group').style.display = 'none';
    document.getElementById('benefit-modal').classList.add('show');
}

function openEditBenefitModal(b) {
    editingBenefitId = b.id;
    document.getElementById('benefit-modal-title').textContent = 'Edit Benefit #' + b.id;
    document.getElementById('b-title').value = b.title;
    document.getElementById('b-provider').value = b.provider;
    document.getElementById('b-category').value = b.category;
    document.getElementById('b-discount').value = b.discountValue;
    document.getElementById('b-savings').value = b.estimatedSavings || 0;
    document.getElementById('b-desc').value = b.description || '';
    document.getElementById('b-terms').value = b.terms || '';
    document.getElementById('b-status').value = b.status || 'active';
    document.getElementById('b-status-group').style.display = 'block';
    document.getElementById('benefit-modal').classList.add('show');
}

function closeBenefitModal() {
    document.getElementById('benefit-modal').classList.remove('show');
}

async function handleSaveBenefit(e) {
    e.preventDefault();
    const body = {
        title: document.getElementById('b-title').value.trim(),
        provider: document.getElementById('b-provider').value.trim(),
        category: document.getElementById('b-category').value,
        discountValue: document.getElementById('b-discount').value.trim(),
        estimatedSavings: parseFloat(document.getElementById('b-savings').value) || 0,
        description: document.getElementById('b-desc').value.trim(),
        terms: document.getElementById('b-terms').value.trim(),
        status: editingBenefitId ? document.getElementById('b-status').value : 'active'
    };

    try {
        if (editingBenefitId) {
            await api('/benefits/' + editingBenefitId, { method: 'PUT', body });
            toast('Benefit updated successfully!', 'success');
        } else {
            await api('/benefits', { method: 'POST', body });
            toast('Benefit added successfully!', 'success');
        }
        closeBenefitModal();
        loadAdminBenefits();
        const stats = await api('/admin/stats');
        document.getElementById('total-benefits-count').textContent = stats.totalBenefits;
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function deleteBenefit(id) {
    if (!confirm('Are you sure you want to delete this benefit?')) return;
    try {
        await api('/benefits/' + id, { method: 'DELETE' });
        toast('Benefit deleted.', 'success');
        loadAdminBenefits();
        const stats = await api('/admin/stats');
        document.getElementById('total-benefits-count').textContent = stats.totalBenefits;
    } catch (err) {
        toast(err.message, 'error');
    }
}

// Student Member Modals
let editingMemberId = null;

function openAddMemberModal() {
    editingMemberId = null;
    document.getElementById('member-modal-title').textContent = 'Add Student Account';
    document.getElementById('m-name').value = '';
    document.getElementById('m-id').value = '';
    document.getElementById('m-id').disabled = false;
    document.getElementById('m-dept').value = 'Computer Science';
    document.getElementById('m-email').value = '';
    document.getElementById('m-pass').value = '';
    document.getElementById('m-pass').required = true;
    document.getElementById('m-pass-label').textContent = 'Password (at least 6 characters)';
    document.getElementById('m-status-group').style.display = 'none';
    document.getElementById('member-modal').classList.add('show');
}

function openEditMemberModal(m) {
    editingMemberId = m.id;
    document.getElementById('member-modal-title').textContent = 'Edit Student: ' + m.fullName;
    document.getElementById('m-name').value = m.fullName;
    document.getElementById('m-id').value = m.username;
    document.getElementById('m-id').disabled = false;
    document.getElementById('m-dept').value = m.department || '';
    document.getElementById('m-email').value = m.email || '';
    document.getElementById('m-status').value = m.cardStatus || 'active';
    document.getElementById('m-pass').value = '';
    document.getElementById('m-pass').required = false;
    document.getElementById('m-pass-label').textContent = 'New Password (leave blank to keep current)';
    document.getElementById('m-status-group').style.display = 'block';
    document.getElementById('member-modal').classList.add('show');
}

function closeMemberModal() {
    document.getElementById('member-modal').classList.remove('show');
}

async function handleSaveMember(e) {
    e.preventDefault();
    const body = {
        fullName: document.getElementById('m-name').value.trim(),
        username: document.getElementById('m-id').value.trim(),
        department: document.getElementById('m-dept').value.trim(),
        email: document.getElementById('m-email').value.trim(),
        password: document.getElementById('m-pass').value,
        cardStatus: editingMemberId ? document.getElementById('m-status').value : 'active'
    };

    try {
        if (editingMemberId) {
            await api('/members/' + editingMemberId, { method: 'PUT', body });
            toast('Student profile updated!', 'success');
        } else {
            await api('/members', { method: 'POST', body });
            toast('Student account created!', 'success');
        }
        closeMemberModal();
        loadAdminMembers();
        const stats = await api('/admin/stats');
        document.getElementById('active-cards-count').textContent = stats.activeCards;
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function renewCard(memberId) {
    if (!confirm('Renew this student ID card for 1 full year?')) return;
    try {
        await api('/members/' + memberId + '/renew-card', { method: 'POST' });
        toast('Student ID card renewed for 1 year!', 'success');
        loadAdminMembers();
    } catch (err) {
        toast(err.message, 'error');
    }
}

async function deleteMember(memberId) {
    if (!confirm('Are you sure you want to delete this student and their claim records?')) return;
    try {
        await api('/members/' + memberId, { method: 'DELETE' });
        toast('Student record deleted.', 'success');
        loadAdminMembers();
        const stats = await api('/admin/stats');
        document.getElementById('active-cards-count').textContent = stats.activeCards;
    } catch (err) {
        toast(err.message, 'error');
    }
}

// ---------------------------------------------------------------- DOM Init
document.addEventListener('DOMContentLoaded', () => {
    const requiredRole = document.body.dataset.role;
    const isGuestPage = document.body.dataset.guest;
    const user = getUser();
    const token = getToken();

    if (isGuestPage && token && user) {
        location.href = dashboardFor(user.role);
        return;
    }

    if (requiredRole) {
        if (!token || !user) {
            location.href = loginPageFor(requiredRole);
            return;
        }
        if (requiredRole === 'student' && user.role !== 'student') {
            location.href = 'student-login.html';
            return;
        }
        if ((requiredRole === 'coordinator' || requiredRole === 'admin') && user.role !== 'coordinator' && user.role !== 'admin') {
            location.href = 'admin-login.html';
            return;
        }

        document.body.classList.remove('auth-pending');

        if (requiredRole === 'student') {
            loadStudentDashboard();
        } else if (requiredRole === 'coordinator' || requiredRole === 'admin') {
            loadAdminDashboard();
        }
    } else {
        document.body.classList.remove('auth-pending');
    }

    // Auto-init benefits catalog if present
    if (document.getElementById('benefits-grid')) {
        loadBenefits();
    }
});
