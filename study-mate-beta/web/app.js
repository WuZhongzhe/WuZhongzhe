const state = {
    conversationId: null,
    conversationTitle: '',
    waiting: false,
    tab: 'today',
    token: localStorage.getItem('mateToken') || '',
    username: '',
    board: {courses: [], tasks: [], plans: []}
};

const elements = {
    messages: document.getElementById('messages'),
    input: document.getElementById('input'),
    send: document.getElementById('send'),
    composer: document.getElementById('composer'),
    newChat: document.getElementById('newChat'),
    board: document.getElementById('board'),
    toolList: document.getElementById('toolList'),
    conversationList: document.getElementById('conversationList'),
    conversationSearch: document.getElementById('conversationSearch'),
    modelInfo: document.getElementById('modelInfo'),
    sessionTag: document.getElementById('sessionTag'),
    refreshBoard: document.getElementById('refreshBoard'),
    accountInfo: document.getElementById('accountInfo'),
    authUser: document.getElementById('authUser'),
    authPass: document.getElementById('authPass'),
    loginBtn: document.getElementById('loginBtn'),
    registerBtn: document.getElementById('registerBtn'),
    logoutBtn: document.getElementById('logoutBtn')
};

const WEEKDAYS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

function escapeHtml(text) {
    return String(text == null ? '' : text)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function todayText() {
    const now = new Date();
    const pad = n => String(n).padStart(2, '0');
    return now.getFullYear() + '-' + pad(now.getMonth() + 1) + '-' + pad(now.getDate());
}

function daysLeft(deadline) {
    if (!deadline) {
        return null;
    }
    const target = new Date(deadline + 'T00:00:00');
    const today = new Date(todayText() + 'T00:00:00');
    return Math.round((target - today) / 86400000);
}

function api(path, options) {
    const config = Object.assign({}, options || {});
    const headers = Object.assign({}, config.headers || {});
    if (state.token) {
        headers['X-Mate-Token'] = state.token;
    }
    config.headers = headers;
    return fetch(path, config);
}

function post(path, body) {
    return api(path, {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify(body || {})
    });
}

async function jsonOf(response) {
    if (!response.ok && response.status >= 500) {
        throw new Error('服务返回 ' + response.status);
    }
    return response.json();
}

function attachTrace(bubble, lines) {
    if (!lines || lines.length === 0) {
        return;
    }
    const details = document.createElement('details');
    details.className = 'trace';
    const summary = document.createElement('summary');
    summary.textContent = '查看工具调用过程（' + lines.length + ' 步）';
    details.appendChild(summary);
    const body = document.createElement('div');
    body.textContent = lines.join('\n');
    details.appendChild(body);
    bubble.appendChild(details);
}

function appendMessage(role, text, trace) {
    const wrapper = document.createElement('div');
    wrapper.className = 'message ' + role;
    const avatar = document.createElement('div');
    avatar.className = 'avatar';
    avatar.textContent = role === 'user' ? '我' : '学';
    const bubble = document.createElement('div');
    bubble.className = 'bubble';
    if (role === 'bot') {
        bubble.innerHTML = Markdown.render(text);
    } else {
        bubble.textContent = text;
    }
    attachTrace(bubble, trace);
    wrapper.appendChild(avatar);
    wrapper.appendChild(bubble);
    elements.messages.appendChild(wrapper);
    elements.messages.scrollTop = elements.messages.scrollHeight;
    return bubble;
}

function setWaiting(waiting) {
    state.waiting = waiting;
    elements.send.disabled = waiting;
    elements.send.textContent = waiting ? '处理中…' : '发送';
}

function setSessionTitle(title) {
    state.conversationTitle = title || '新会话';
    elements.sessionTag.textContent = state.conversationTitle;
}

async function sendMessage(text) {
    if (!text || state.waiting) {
        return;
    }
    appendMessage('user', text);
    elements.input.value = '';
    setWaiting(true);
    const thinking = appendMessage('bot', '正在处理…');
    try {
        const data = await jsonOf(await post('/api/chat', {
            conversationId: state.conversationId,
            message: text
        }));
        state.conversationId = data.conversationId;
        localStorage.setItem('mateConversationId', data.conversationId);
        setSessionTitle(data.title);
        thinking.innerHTML = Markdown.render(data.reply);
        attachTrace(thinking, data.trace);
        await loadConversations();
        await loadBoard();
    } catch (error) {
        thinking.textContent = '请求失败：' + error.message;
    } finally {
        setWaiting(false);
        elements.input.focus();
    }
}

async function loadBoard() {
    try {
        const response = await api('/api/board');
        state.board = await jsonOf(response);
        renderBoard();
    } catch (error) {
        elements.board.innerHTML = '<div class="empty">面板加载失败</div>';
    }
}

function renderBoard() {
    const board = state.board;
    if (state.tab === 'courses') {
        renderCourses(board.courses);
    } else if (state.tab === 'tasks') {
        renderTasks(board.tasks);
    } else if (state.tab === 'plans') {
        renderPlans(board.plans);
    } else {
        renderToday(board);
    }
}

function renderCourses(courses) {
    if (!courses || courses.length === 0) {
        elements.board.innerHTML = '<div class="empty">课表还是空的，试着说「周三上午有数据结构，在 A301」</div>';
        return;
    }
    let html = '';
    for (let day = 1; day <= 7; day++) {
        const list = courses.filter(c => c.dayOfWeek === day)
            .sort((a, b) => String(a.startTime).localeCompare(String(b.startTime)));
        if (list.length === 0) {
            continue;
        }
        html += '<div class="day-block"><div class="day-title">' + WEEKDAYS[day - 1] + '</div>';
        for (const course of list) {
            html += '<div class="item course-item"><div class="course-info"><strong>' + escapeHtml(course.name) + '</strong>'
                + ' <span class="meta">' + escapeHtml(course.startTime) + '-' + escapeHtml(course.endTime) + '</span>'
                + (course.location ? '<div class="meta">@ ' + escapeHtml(course.location) + '</div>' : '')
                + '</div><div class="course-actions">'
                + '<button type="button" class="edit-course-btn" data-course-id="' + escapeHtml(course.id || '') + '">修改</button>'
                + '<button type="button" class="delete-course-btn" data-course-id="' + escapeHtml(course.id || '') + '">删除</button>'
                + '</div></div>';
            html += '<form class="edit-course" data-course-id="' + escapeHtml(course.id || '') + '" hidden>'
                + '<label>名称<input name="name" value="' + escapeHtml(course.name || '') + '"></label>'
                + '<label>星期<select name="dayOfWeek">';
            for (let d = 1; d <= 7; d++) {
                html += '<option value="' + d + '"' + (Number(course.dayOfWeek) === d ? ' selected' : '') + '>' + WEEKDAYS[d - 1] + '</option>';
            }
            html += '</select></label>'
                + '<label>开始<input name="startTime" value="' + escapeHtml(course.startTime || '') + '"></label>'
                + '<label>结束<input name="endTime" value="' + escapeHtml(course.endTime || '') + '"></label>'
                + '<label>地点<input name="location" value="' + escapeHtml(course.location || '') + '"></label>'
                + '<label>教师<input name="teacher" value="' + escapeHtml(course.teacher || '') + '"></label>'
                + '<div class="edit-actions"><button type="submit" class="save-course">保存</button>'
                + '<button type="button" class="cancel-edit">取消</button></div>'
                + '</form>';
        }
        html += '</div>';
    }
    elements.board.innerHTML = html;
}

function renderTasks(tasks) {
    if (!tasks || tasks.length === 0) {
        elements.board.innerHTML = '<div class="empty">还没有任务，试着说「下周三前要交实验报告」</div>';
        return;
    }
    const sorted = tasks.slice().sort((a, b) => String(a.deadline).localeCompare(String(b.deadline)));
    let html = '';
    for (const task of sorted) {
        const left = daysLeft(task.deadline);
        let badge = '';
        if (left !== null && !task.done) {
            if (left < 0) {
                badge = '<span class="badge danger">已逾期 ' + (-left) + ' 天</span>';
            } else if (left <= 3) {
                badge = '<span class="badge warn">' + (left === 0 ? '今天截止' : '还剩 ' + left + ' 天') + '</span>';
            } else {
                badge = '<span class="badge">还剩 ' + left + ' 天</span>';
            }
        }
        html += '<div class="card"><div class="item' + (task.done ? ' done' : '') + '">'
            + '<div><strong>' + escapeHtml(task.title) + '</strong> ' + badge
            + '<div class="meta">截止 ' + escapeHtml(task.deadline)
            + (task.course ? ' · ' + escapeHtml(task.course) : '') + '</div>'
            + '</div></div></div>';
    }
    elements.board.innerHTML = html;
}

function itemButtons(planId, date, done) {
    return '<div class="item-actions">'
        + '<button type="button" class="item-action" data-item-action="' + (done ? 'undo' : 'done') + '"'
        + ' data-plan-id="' + escapeHtml(planId || '') + '" data-date="' + escapeHtml(date) + '">'
        + (done ? '取消完成' : '标记完成') + '</button>'
        + '<button type="button" class="item-action" data-item-action="postpone"'
        + ' data-plan-id="' + escapeHtml(planId || '') + '" data-date="' + escapeHtml(date) + '">顺延一天</button>'
        + '</div>';
}

function renderPlans(plans) {
    if (!plans || plans.length === 0) {
        elements.board.innerHTML = '<div class="empty">还没有计划，试着说「帮我制定复习计划」</div>';
        return;
    }
    let html = '';
    for (let planIndex = 0; planIndex < plans.length; planIndex++) {
        const plan = plans[planIndex];
        const total = plan.items ? plan.items.length : 0;
        const finished = plan.items ? plan.items.filter(i => i.done).length : 0;
        const percent = total === 0 ? 0 : Math.round(finished * 100 / total);
        html += '<div class="card"><div class="card-head"><h4>' + escapeHtml(plan.goal) + '</h4>'
            + '<button type="button" class="delete-plan" data-plan-id="' + escapeHtml(plan.id || '') + '"'
            + ' data-plan-index="' + planIndex + '">删除</button></div>'
            + '<div class="meta">' + escapeHtml(plan.startDate) + ' ~ ' + escapeHtml(plan.endDate)
            + ' · 每日 ' + plan.dailyMinutes + ' 分钟</div>'
            + '<div class="progress"><div style="width:' + percent + '%"></div></div>'
            + '<div class="meta">进度 ' + percent + '%（' + finished + '/' + total + ' 天）</div>';
        if (plan.items && plan.items.length > 0) {
            html += '<div class="plan-items">';
            for (const item of plan.items.slice(0, 6)) {
                html += '<div class="item plan-item' + (item.done ? ' done' : '') + '">'
                    + '<div class="plan-item-main"><span class="meta">' + escapeHtml(item.date) + '</span>'
                    + '<span>' + escapeHtml(item.content) + '</span></div>'
                    + itemButtons(plan.id, item.date, item.done)
                    + '</div>';
            }
            if (plan.items.length > 6) {
                html += '<div class="meta">… 还有 ' + (plan.items.length - 6) + ' 天</div>';
            }
            html += '</div>';
        }
        html += '</div>';
    }
    elements.board.innerHTML = html;
}

function guideCard(board) {
    const empty = (board.courses || []).length === 0 && (board.tasks || []).length === 0
        && (board.plans || []).length === 0;
    if (!empty) {
        return '';
    }
    return '<div class="card guide"><h4>三步开始使用</h4>'
        + '<div class="guide-step"><b>1</b> 说一句目标，例如「10 天后考离散数学，帮我安排复习」</div>'
        + '<div class="guide-step"><b>2</b> 右侧计划页会拆成逐日安排，今日页只显示今天该做的</div>'
        + '<div class="guide-step"><b>3</b> 做完直接点「标记完成」，来不及就点「顺延一天」</div>'
        + '</div>';
}

function renderToday(board) {
    const today = todayText();
    const weekdayIndex = new Date().getDay();
    const dayMap = [7, 1, 2, 3, 4, 5, 6];
    const todayCourses = (board.courses || []).filter(c => c.dayOfWeek === dayMap[weekdayIndex]);
    const urgent = (board.tasks || []).filter(t => !t.done && daysLeft(t.deadline) !== null && daysLeft(t.deadline) <= 3);
    let todayItems = [];
    for (const plan of (board.plans || [])) {
        for (const item of (plan.items || [])) {
            if (item.date === today) {
                todayItems.push({
                    planId: plan.id,
                    goal: plan.goal,
                    content: item.content,
                    minutes: item.minutes,
                    date: item.date,
                    done: item.done
                });
            }
        }
    }

    let html = guideCard(board);

    html += '<div class="card"><h4>临近截止</h4>';
    if (urgent.length === 0) {
        html += '<div class="meta">三天内没有截止事项</div>';
    } else {
        for (const task of urgent) {
            const left = daysLeft(task.deadline);
            html += '<div class="item"><div>' + escapeHtml(task.title)
                + '<div class="meta">' + escapeHtml(task.deadline)
                + (left < 0 ? ' · 已逾期' : left === 0 ? ' · 今天截止' : ' · 还剩 ' + left + ' 天')
                + '</div></div></div>';
        }
    }
    html += '</div>';

    html += '<div class="card"><h4>今日计划项</h4>';
    if (todayItems.length === 0) {
        html += '<div class="meta">今天没有安排的学习项，可以说一句复习目标生成计划</div>';
    } else {
        for (const item of todayItems) {
            html += '<div class="item today-item' + (item.done ? ' done' : '') + '">'
                + '<div class="today-item-main"><span>' + escapeHtml(item.content) + '</span>'
                + '<div class="meta">' + escapeHtml(item.goal) + ' · ' + item.minutes + ' 分钟</div></div>'
                + itemButtons(item.planId, item.date, item.done)
                + '</div>';
        }
    }
    html += '</div>';

    html += '<div class="card"><h4>今日课程</h4>';
    if (todayCourses.length === 0) {
        html += '<div class="meta">今天没有课</div>';
    } else {
        for (const course of todayCourses) {
            html += '<div class="item"><div><strong>' + escapeHtml(course.name) + '</strong>'
                + '<div class="meta">' + escapeHtml(course.startTime) + '-' + escapeHtml(course.endTime)
                + (course.location ? ' @ ' + escapeHtml(course.location) : '') + '</div></div></div>';
        }
    }
    html += '</div>';
    elements.board.innerHTML = html;
}

async function loadTools() {
    try {
        const response = await api('/api/tools');
        const data = await jsonOf(response);
        elements.modelInfo.textContent = data.model;
        elements.toolList.innerHTML = '';
        data.tools.forEach(tool => {
            const item = document.createElement('li');
            item.textContent = tool.name;
            item.title = tool.description;
            elements.toolList.appendChild(item);
        });
    } catch (error) {
        elements.modelInfo.textContent = '服务未连接';
    }
}

function renderConversationList(rows) {
    elements.conversationList.innerHTML = '';
    (rows || []).forEach(row => {
        const item = document.createElement('li');
        const id = row.id || '';
        if (id === state.conversationId) {
            item.className = 'active';
        }
        const title = document.createElement('span');
        title.className = 'conv-title';
        title.textContent = row.title || '新会话';
        const time = document.createElement('span');
        time.className = 'conv-time';
        time.textContent = (row.updatedAt || '').slice(5, 16);
        item.appendChild(title);
        item.appendChild(time);
        item.onclick = () => switchConversation(id);
        elements.conversationList.appendChild(item);
    });
}

async function loadConversations() {
    try {
        const response = await api('/api/conversations');
        const data = await jsonOf(response);
        renderConversationList(data.conversations);
    } catch (error) {
        // 会话列表加载失败不影响聊天
    }
}

async function searchConversations(keyword) {
    const query = (keyword || '').trim();
    const path = query ? '/api/conversations/search?q=' + encodeURIComponent(query) : '/api/conversations';
    try {
        const response = await api(path);
        const data = await jsonOf(response);
        renderConversationList(data.conversations);
    } catch (error) {
        // 搜索失败保留当前列表
    }
}

async function loadHistory(id) {
    const response = await api('/api/history?id=' + encodeURIComponent(id));
    const data = await jsonOf(response);
    elements.messages.innerHTML = '';
    setSessionTitle(data.title);
    const messages = data.messages || [];
    if (messages.length === 0) {
        appendMessage('bot', '这个会话还没有消息，直接提问即可。');
        return;
    }
    messages.forEach(message => {
        appendMessage(message.role === 'user' ? 'user' : 'bot',
            message.content, null);
    });
    const bubbles = elements.messages.querySelectorAll('.message.bot .bubble');
    if (bubbles.length > 0) {
        attachTrace(bubbles[bubbles.length - 1], data.traces);
    }
}

async function switchConversation(id) {
    state.conversationId = id;
    localStorage.setItem('mateConversationId', id);
    await loadConversations();
    try {
        await loadHistory(id);
    } catch (error) {
        elements.messages.innerHTML = '';
        appendMessage('bot', '历史消息加载失败，继续提问即可。');
    }
}

function newConversation() {
    state.conversationId = null;
    localStorage.removeItem('mateConversationId');
    setSessionTitle('新会话');
    elements.messages.innerHTML = '';
    appendMessage('bot', '新的会话已开启。告诉我你要学什么、什么时候截止就行。');
    loadConversations();
}

function updateAccount() {
    if (state.username && state.username !== 'guest') {
        elements.accountInfo.textContent = '当前账户：' + state.username;
        elements.logoutBtn.hidden = false;
    } else {
        elements.accountInfo.textContent = '当前：访客，注册后数据独立保存';
        elements.logoutBtn.hidden = true;
    }
}

async function loadMe() {
    try {
        const response = await api('/api/auth/me');
        const data = await jsonOf(response);
        state.username = data.guest ? '' : data.username;
    } catch (error) {
        state.username = '';
    }
    updateAccount();
}

async function authenticate(mode) {
    const username = elements.authUser.value.trim();
    const password = elements.authPass.value;
    if (!username || !password) {
        window.alert('请填写用户名和密码，密码至少 4 位。');
        return;
    }
    try {
        const response = await post('/api/auth/' + mode, {username: username, password: password});
        const data = await jsonOf(response);
        if (!data.ok) {
            window.alert(data.error || '操作失败');
            return;
        }
        state.token = data.token;
        state.username = data.username;
        localStorage.setItem('mateToken', data.token);
        elements.authPass.value = '';
        updateAccount();
        state.conversationId = null;
        localStorage.removeItem('mateConversationId');
        newConversation();
        await loadBoard();
    } catch (error) {
        window.alert('操作失败：' + error.message);
    }
}

async function logout() {
    try {
        await post('/api/auth/logout', {});
    } catch (error) {
        // 退出失败也清掉本地凭证
    }
    state.token = '';
    state.username = '';
    localStorage.removeItem('mateToken');
    updateAccount();
    state.conversationId = null;
    localStorage.removeItem('mateConversationId');
    newConversation();
    await loadBoard();
}

// ---------- 事件绑定 ----------

document.querySelectorAll('.tab').forEach(tab => {
    tab.addEventListener('click', () => {
        document.querySelectorAll('.tab').forEach(t => t.classList.remove('active'));
        tab.classList.add('active');
        state.tab = tab.dataset.tab;
        renderBoard();
    });
});

elements.composer.addEventListener('submit', event => {
    event.preventDefault();
    sendMessage(elements.input.value.trim());
});

elements.newChat.addEventListener('click', newConversation);
elements.refreshBoard.addEventListener('click', loadBoard);
elements.loginBtn.addEventListener('click', () => authenticate('login'));
elements.registerBtn.addEventListener('click', () => authenticate('register'));
elements.logoutBtn.addEventListener('click', logout);

let searchTimer = null;
elements.conversationSearch.addEventListener('input', () => {
    window.clearTimeout(searchTimer);
    const keyword = elements.conversationSearch.value;
    searchTimer = window.setTimeout(() => searchConversations(keyword), 200);
});

document.querySelectorAll('.chip').forEach(chip => {
    chip.addEventListener('click', () => {
        sendMessage(chip.dataset.example);
    });
});

elements.board.addEventListener('click', async event => {
    const button = event.target.closest('[data-item-action]');
    if (!button) {
        return;
    }
    button.disabled = true;
    try {
        const response = await post('/api/plans/item', {
            planId: button.dataset.planId,
            date: button.dataset.date,
            action: button.dataset.itemAction
        });
        const data = await jsonOf(response);
        if (!data.ok) {
            window.alert(data.error || '操作失败');
            button.disabled = false;
            return;
        }
        await loadBoard();
    } catch (error) {
        window.alert('操作失败：' + error.message);
        button.disabled = false;
    }
});

elements.board.addEventListener('click', async event => {
    const button = event.target.closest('.delete-plan');
    if (!button) {
        return;
    }
    const card = button.closest('.card');
    const title = card && card.querySelector('h4') ? card.querySelector('h4').textContent : '该计划';
    if (!window.confirm('确定删除计划「' + title + '」吗？此操作不可撤销。')) {
        return;
    }
    button.disabled = true;
    try {
        const response = await post('/api/plans/delete', {
            id: button.dataset.planId,
            index: String(Number(button.dataset.planIndex) + 1)
        });
        const data = await jsonOf(response);
        if (!data.ok) {
            window.alert(data.error || '删除失败');
            button.disabled = false;
            return;
        }
        await loadBoard();
    } catch (error) {
        window.alert('删除失败：' + error.message);
        button.disabled = false;
    }
});

elements.board.addEventListener('click', async event => {
    const editButton = event.target.closest('.edit-course-btn');
    if (editButton) {
        const form = editButton.closest('.course-item').nextElementSibling;
        if (form && form.classList.contains('edit-course')) {
            form.hidden = !form.hidden;
            if (!form.hidden) {
                form.querySelector('input').focus();
            }
        }
        return;
    }
    const cancelButton = event.target.closest('.cancel-edit');
    if (cancelButton) {
        cancelButton.closest('form').hidden = true;
        return;
    }
    const deleteButton = event.target.closest('.delete-course-btn');
    if (!deleteButton) {
        return;
    }
    const card = deleteButton.closest('.course-item');
    const title = card.querySelector('strong') ? card.querySelector('strong').textContent : '该课程';
    if (!window.confirm('确定删除课程「' + title + '」吗？此操作不可撤销。')) {
        return;
    }
    deleteButton.disabled = true;
    try {
        const response = await post('/api/courses/delete', {id: deleteButton.dataset.courseId});
        const result = await jsonOf(response);
        if (!result.ok) {
            window.alert(result.error || '删除失败');
            deleteButton.disabled = false;
            return;
        }
        await loadBoard();
    } catch (error) {
        window.alert('删除失败：' + error.message);
        deleteButton.disabled = false;
    }
});

elements.board.addEventListener('submit', async event => {
    const form = event.target.closest('.edit-course');
    if (!form) {
        return;
    }
    event.preventDefault();
    const payload = {id: form.dataset.courseId};
    ['name', 'dayOfWeek', 'startTime', 'endTime', 'location', 'teacher'].forEach(key => {
        payload[key] = form.elements[key].value.trim();
    });
    const saveButton = form.querySelector('.save-course');
    saveButton.disabled = true;
    try {
        const response = await post('/api/courses/update', payload);
        const result = await jsonOf(response);
        if (!result.ok) {
            window.alert(result.error || '修改失败');
            saveButton.disabled = false;
            return;
        }
        await loadBoard();
    } catch (error) {
        window.alert('修改失败：' + error.message);
        saveButton.disabled = false;
    }
});

state.conversationId = localStorage.getItem('mateConversationId');
setSessionTitle(state.conversationId ? '' : '新会话');

const tabParam = new URLSearchParams(window.location.search).get('tab');
if (tabParam && ['today', 'courses', 'tasks', 'plans'].indexOf(tabParam) >= 0) {
    state.tab = tabParam;
    document.querySelectorAll('.tab').forEach(t => {
        t.classList.toggle('active', t.dataset.tab === tabParam);
    });
}

(async function init() {
    await loadMe();
    loadTools();
    await loadConversations();
    await loadBoard();
    if (state.conversationId) {
        try {
            await loadHistory(state.conversationId);
        } catch (error) {
            elements.messages.innerHTML = '';
            appendMessage('bot', '历史消息加载失败，可以直接继续提问。');
        }
    }
    elements.input.focus();
})();
