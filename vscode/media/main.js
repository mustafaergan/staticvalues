// The Static Values view: search box, table, edit dialog. The extension host does the talking to the agent.
(function () {
    const vscode = acquireVsCodeApi();
    const $ = id => document.getElementById(id);
    const IN_PLACE = 'Rewrite the existing string in place';

    const app = $('app'), query = $('query'), where = $('where'), scope = $('scope');
    const matchCase = $('matchCase'), maps = $('maps'), body = $('rows'), status = $('status');
    const menu = $('menu'), dialog = $('dialog');
    let rows = [];
    let selected = -1;
    let editing = null;
    let timer;

    function search() {
        clearTimeout(timer);
        vscode.postMessage({
            type: 'search', app: app.value, query: query.value, where: where.value, scope: scope.value,
            matchCase: matchCase.checked, maps: maps.checked,
        });
    }

    function later() {
        clearTimeout(timer);
        timer = setTimeout(search, 350);
    }

    function originText(origin) {
        return origin === 'project' ? 'Project' : origin === 'jdk' ? 'JDK' : 'Library';
    }

    function kindText(row) {
        const kind = row.mapEntry ? 'map entry' : row.isFinal ? 'final field' : 'field';
        return row.changed ? kind + ', changed' : kind;
    }

    function render() {
        body.textContent = '';
        rows.forEach((row, i) => {
            const tr = document.createElement('tr');
            if (row.changed) tr.classList.add('changed');
            if (i === selected) tr.classList.add('selected');
            const value = row.value === null ? 'null' : row.value + (row.truncated ? '…' : '');
            [row.key, value, kindText(row), originText(row.origin)].forEach((text, c) => {
                const td = document.createElement('td');
                td.textContent = text;
                if (c < 2) td.title = row.changed && c === 1 ? text + '\n\nOriginal: ' + row.original : text;
                if (c === 1 && row.value === null) td.classList.add('null');
                tr.appendChild(td);
            });
            tr.addEventListener('click', () => select(i));
            tr.addEventListener('dblclick', () => edit(row));
            tr.addEventListener('contextmenu', e => {
                e.preventDefault();
                select(i);
                showMenu(e.clientX, e.clientY, row);
            });
            body.appendChild(tr);
        });
    }

    function select(i) {
        selected = i;
        Array.from(body.children).forEach((tr, k) => tr.classList.toggle('selected', k === i));
    }

    function showMenu(x, y, row) {
        menu.querySelector('[data-action="revert"]').disabled = !row.changed;
        menu.querySelector('[data-action="copyValue"]').disabled = row.value === null;
        menu.hidden = false;
        menu.style.left = Math.min(x, window.innerWidth - menu.offsetWidth - 4) + 'px';
        menu.style.top = Math.min(y, window.innerHeight - menu.offsetHeight - 4) + 'px';
    }

    menu.addEventListener('click', e => {
        const action = e.target.dataset.action;
        const row = rows[selected];
        menu.hidden = true;
        if (!action || !row) return;
        if (action === 'edit') edit(row);
        if (action === 'revert') vscode.postMessage({ type: 'revert', app: app.value, row });
        if (action === 'copyKey') vscode.postMessage({ type: 'copy', text: row.key });
        if (action === 'copyValue') vscode.postMessage({ type: 'copy', text: row.value });
    });
    document.addEventListener('click', e => { if (!menu.contains(e.target)) menu.hidden = true; });

    function edit(row) {
        editing = row;
        $('dialogKey').textContent = row.key;
        $('dialogValue').value = row.value === null ? '' : row.value;
        const mode = $('dialogMode');
        mode.textContent = '';
        mode.add(new Option(row.mapEntry ? 'Put a new string into the map' : 'Assign a new string to the field', 'assign'));
        if (row.value !== null) mode.add(new Option(IN_PLACE, 'inplace'));
        // A final String is usually a compile-time constant: its users hold the literal, not the field.
        mode.value = row.isFinal && !row.mapEntry && row.value !== null ? 'inplace' : 'assign';
        hint();
        dialog.hidden = false;
        $('dialogValue').focus();
        $('dialogValue').select();
    }

    function hint() {
        const row = editing;
        let text;
        if ($('dialogMode').value === 'inplace') {
            text = 'The string object itself is changed, so code that uses it as an inlined constant sees the new text too. '
                + 'Every other use of the same literal in the application changes as well. Text that the compiler '
                + 'merged into a longer constant ("prefix" + CONSTANT) cannot be changed.';
        } else if (row.mapEntry) {
            text = 'Calls put on the map. Fails if the map is unmodifiable.';
        } else if (row.isFinal) {
            text = 'Code that reads the field at run time sees the new value. Compile-time constants are inlined where '
                + 'they are used, so for those choose "' + IN_PLACE + '".';
        } else {
            text = 'The field points to a new string; the next read of the field sees it.';
        }
        if (row.truncated) text += ' Only the beginning of this long value is shown; applying replaces the whole value.';
        $('dialogHint').textContent = text;
    }

    function closeDialog() {
        dialog.hidden = true;
        editing = null;
    }

    function apply() {
        if (!editing) return;
        vscode.postMessage({
            type: 'set', app: app.value, row: editing, value: $('dialogValue').value,
            inPlace: $('dialogMode').value === 'inplace',
        });
        closeDialog();
    }

    $('dialogMode').addEventListener('change', hint);
    $('dialogApply').addEventListener('click', apply);
    $('dialogCancel').addEventListener('click', closeDialog);
    dialog.addEventListener('keydown', e => {
        if (e.key === 'Escape') closeDialog();
        if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) apply();
    });

    query.addEventListener('input', later);
    query.addEventListener('keydown', e => { if (e.key === 'Enter') search(); });
    [app, where, scope, matchCase, maps].forEach(el => el.addEventListener('change', search));
    $('refresh').addEventListener('click', search);
    $('attach').addEventListener('click', () => vscode.postMessage({ type: 'attach' }));
    $('detach').addEventListener('click', () => vscode.postMessage({ type: 'detach', app: app.value }));
    document.addEventListener('keydown', e => {
        // Only when no control has the focus: Enter on a button or a list must not also open the editor.
        const free = !document.activeElement || document.activeElement === document.body;
        if (e.key === 'Enter' && dialog.hidden && free && rows[selected]) edit(rows[selected]);
    });

    window.addEventListener('message', event => {
        const m = event.data;
        if (m.type === 'apps') {
            const previous = app.value;
            app.textContent = '';
            if (m.apps.length === 0) app.add(new Option('No running application', ''));
            m.apps.forEach(a => app.add(new Option(a.title, a.id)));
            // Keep the selected application; otherwise show the one started last.
            app.value = m.apps.some(a => a.id === previous) ? previous : (m.apps.length ? m.apps[m.apps.length - 1].id : '');
            app.disabled = m.apps.length === 0;
            $('detach').disabled = m.apps.length === 0;
            if (dialog.hidden === false && !m.apps.some(a => a.id === previous)) closeDialog();
            search();
        } else if (m.type === 'rows') {
            rows = m.rows;
            selected = -1;
            status.textContent = m.status;
            status.classList.toggle('error', !!m.error);
            render();
        } else if (m.type === 'changed') {
            search();
        }
    });

    vscode.postMessage({ type: 'ready' });
})();
