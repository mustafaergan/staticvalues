import * as vscode from 'vscode';
import * as fs from 'fs';
import * as path from 'path';
import { randomBytes } from 'crypto';
import { AgentServer, AgentSession, StaticEntry } from './agent';
import { attachTo, listJvms, shortName } from './attach';

const AGENT_JAR = 'staticvalues-agent.jar';

export function activate(context: vscode.ExtensionContext): void {
    const view = new StaticValuesView(context);
    const server = new AgentServer(() => view.sessionsChanged());
    view.server = server;

    context.subscriptions.push(
        { dispose: () => server.dispose() },
        vscode.window.registerWebviewViewProvider('staticValues.view', view,
            { webviewOptions: { retainContextWhenHidden: true } }),
        vscode.debug.registerDebugConfigurationProvider('java', new AgentConfigurationProvider(context, server)),
        vscode.commands.registerCommand('staticValues.show', () =>
            vscode.commands.executeCommand('staticValues.view.focus')),
        vscode.commands.registerCommand('staticValues.attachRunning', () => view.attachRunning()),
        vscode.commands.registerCommand('staticValues.toggle', async () => {
            const on = settings().get<boolean>('attach', true);
            await settings().update('attach', !on, vscode.ConfigurationTarget.Global);
            vscode.window.showInformationMessage(
                `Static Values: attaching is ${!on ? 'on' : 'off'}. Takes effect on the next Run or Debug.`);
        }),
    );
}

export function deactivate(): void {
    // subscriptions close the server
}

function settings(): vscode.WorkspaceConfiguration {
    return vscode.workspace.getConfiguration('staticValues');
}

/** Adds the bundled agent to Java launch configurations (Run and Debug) of the Java Debugger extension. */
class AgentConfigurationProvider implements vscode.DebugConfigurationProvider {
    constructor(private readonly context: vscode.ExtensionContext, private readonly server: AgentServer) {}

    async resolveDebugConfigurationWithSubstitutedVariables(
        _folder: vscode.WorkspaceFolder | undefined,
        config: vscode.DebugConfiguration,
    ): Promise<vscode.DebugConfiguration> {
        if (config.request !== 'launch' || !settings().get<boolean>('attach', true)) return config;

        const agent = this.context.asAbsolutePath(path.join('agent', AGENT_JAR));
        if (!fs.existsSync(agent)) return config;

        const vmArgs: string = Array.isArray(config.vmArgs) ? config.vmArgs.join(' ') : (config.vmArgs ?? '');
        if (vmArgs.includes(AGENT_JAR)) return config;

        let port: number;
        try {
            port = await this.server.port();
        } catch {
            return config;
        }
        // "+" separates the options: it needs no quoting in cmd, PowerShell or sh when the launch goes through a terminal.
        const name = String(config.name || config.mainClass || '').replace(/[^A-Za-z0-9_.-]/g, '_');
        const options = `port=${port}+token=${this.server.token}+project=vscode+name=${name}`;
        config.vmArgs = `${vmArgs} "-javaagent:${agent}=${options}"`.trim();
        return config;
    }
}

/** The "Static Values" panel: a webview with the search box and the table; this side talks to the agents. */
class StaticValuesView implements vscode.WebviewViewProvider {
    server!: AgentServer;
    private view: vscode.WebviewView | undefined;
    private searchId = 0;

    constructor(private readonly context: vscode.ExtensionContext) {}

    resolveWebviewView(view: vscode.WebviewView): void {
        this.view = view;
        const media = vscode.Uri.joinPath(this.context.extensionUri, 'media');
        view.webview.options = { enableScripts: true, localResourceRoots: [media] };
        view.webview.html = this.html(view.webview, media);
        view.webview.onDidReceiveMessage(m => this.receive(m).catch(e =>
            vscode.window.showErrorMessage(`Static Values: ${message(e)}`)));
        view.onDidDispose(() => { this.view = undefined; });
    }

    sessionsChanged(): void {
        this.view?.webview.postMessage({
            type: 'apps',
            apps: this.server.sessions.map(s => ({ id: s.id, title: s.title })),
        });
    }

    private session(id: string): AgentSession | undefined {
        return this.server.sessions.find(s => s.id === id);
    }

    private async receive(m: any): Promise<void> {
        switch (m.type) {
            case 'ready':
                this.sessionsChanged();
                break;
            case 'search':
                await this.search(m);
                break;
            case 'set':
                await this.change(m.app, m.row as StaticEntry, String(m.value), !!m.inPlace);
                break;
            case 'revert': {
                const original = this.session(m.app)?.changes.get(m.row?.id);
                if (original) await this.change(m.app, m.row as StaticEntry, original.original, original.inPlace);
                break;
            }
            case 'copy':
                await vscode.env.clipboard.writeText(String(m.text ?? ''));
                break;
            case 'attach':
                await this.attachRunning();
                break;
            case 'detach':
                this.session(m.app)?.disconnect();
                break;
        }
    }

    /** Lists the running Java processes and loads the agent into the chosen one, without restarting it. */
    async attachRunning(): Promise<void> {
        const agent = this.context.asAbsolutePath(path.join('agent', AGENT_JAR));
        try {
            const jvms = await vscode.window.withProgress(
                { location: vscode.ProgressLocation.Window, title: 'Static Values: listing Java applications' },
                () => listJvms(agent, new Set(this.server.sessions.map(s => s.pid))));
            if (jvms.length === 0) {
                vscode.window.showInformationMessage('Static Values: no other running Java application was found.');
                return;
            }
            const picked = await vscode.window.showQuickPick(
                jvms.map(jvm => ({ label: jvm.displayName || 'Java process', description: `pid ${jvm.pid}`, jvm })),
                { title: 'Attach to Running Application', placeHolder: 'The application is not restarted', matchOnDescription: true });
            if (!picked) return;
            const port = await this.server.port();
            const options = `port=${port}+token=${this.server.token}+project=vscode+name=${shortName(picked.jvm)}`;
            await vscode.window.withProgress(
                { location: vscode.ProgressLocation.Window, title: `Static Values: attaching to pid ${picked.jvm.pid}` },
                () => attachTo(agent, picked.jvm, options));
            // The agent connects on its own; the application appears in the list when it has.
            await vscode.commands.executeCommand('staticValues.view.focus');
        } catch (e) {
            vscode.window.showErrorMessage(`Static Values: ${message(e)}`);
        }
    }

    private async search(m: any): Promise<void> {
        const id = ++this.searchId;
        const session = this.session(m.app);
        if (!session) {
            this.post({ type: 'rows', rows: [], status: 'No application attached. Start one with Run or Debug, or use Attach for one that is already running.' });
            return;
        }
        const limit = Math.max(100, settings().get<number>('maxRows', 5000));
        try {
            const result = await session.scan({
                scope: m.scope, query: m.query ?? '', where: m.where, matchCase: !!m.matchCase, limit, maps: !!m.maps,
            });
            if (id !== this.searchId) return;
            const rows = result.rows.map(r => {
                const change = session.changes.get(r.id);
                return { ...r, changed: !!change, original: change?.original };
            });
            const n = rows.length;
            let status = `${n} ${n === 1 ? 'string' : 'strings'} in ${result.classes} ${result.classes === 1 ? 'class' : 'classes'}`;
            if (result.truncated) status += ` — only the first ${limit} are shown, narrow the search`;
            if (session.changes.size > 0) status += ` — ${session.changes.size} changed`;
            this.post({ type: 'rows', rows, status });
        } catch (e) {
            if (id === this.searchId) this.post({ type: 'rows', rows: [], status: message(e), error: true });
        }
    }

    private async change(app: string, row: StaticEntry, value: string, inPlace: boolean): Promise<void> {
        const session = this.session(app);
        if (!session) return;
        try {
            await session.set(row, value, inPlace);
            this.post({ type: 'changed' });
        } catch (e) {
            vscode.window.showErrorMessage(`Static Values: cannot change ${row.key}: ${message(e)}`);
        }
    }

    private post(m: unknown): void {
        this.view?.webview.postMessage(m);
    }

    private html(webview: vscode.Webview, media: vscode.Uri): string {
        const nonce = randomBytes(16).toString('hex');
        const css = webview.asWebviewUri(vscode.Uri.joinPath(media, 'main.css'));
        const js = webview.asWebviewUri(vscode.Uri.joinPath(media, 'main.js'));
        return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src ${webview.cspSource}; script-src 'nonce-${nonce}';">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<link href="${css}" rel="stylesheet">
</head>
<body>
<div class="bar">
  <select id="app" title="Running application"></select>
  <button id="attach" class="secondary" title="Attach to a Java application that is already running, without restarting it">Attach…</button>
  <button id="detach" class="secondary" title="Disconnect from the selected application. It keeps running and can be attached again." disabled>Detach</button>
  <input id="query" type="text" placeholder="Search by key or value" spellcheck="false">
  <select id="where" title="Where to search">
    <option value="both">Key and value</option>
    <option value="key">Key</option>
    <option value="value">Value</option>
  </select>
  <select id="scope" title="Which classes">
    <option value="project">Project classes</option>
    <option value="app">Project and libraries</option>
    <option value="all">Everything (with JDK)</option>
  </select>
  <label><input id="matchCase" type="checkbox">Match case</label>
  <label><input id="maps" type="checkbox" checked>Map entries</label>
  <button id="refresh" title="Read the values again">Refresh</button>
</div>
<div class="table">
  <table>
    <thead><tr><th class="k">Key</th><th class="v">Value</th><th class="t">Kind</th><th class="o">From</th></tr></thead>
    <tbody id="rows"></tbody>
  </table>
</div>
<div id="status" class="status"></div>
<div id="menu" class="menu" hidden>
  <button data-action="edit">Change Value…</button>
  <button data-action="revert">Revert to Original</button>
  <button data-action="copyKey">Copy Key</button>
  <button data-action="copyValue">Copy Value</button>
</div>
<div id="dialog" class="overlay" hidden>
  <div class="dialog">
    <div id="dialogKey" class="dialog-key"></div>
    <textarea id="dialogValue" rows="5" spellcheck="false"></textarea>
    <select id="dialogMode"></select>
    <div id="dialogHint" class="hint"></div>
    <div class="buttons">
      <button id="dialogApply">Apply</button>
      <button id="dialogCancel" class="secondary">Cancel</button>
    </div>
  </div>
</div>
<script nonce="${nonce}" src="${js}"></script>
</body>
</html>`;
    }
}

function message(e: unknown): string {
    return e instanceof Error ? e.message : String(e);
}
