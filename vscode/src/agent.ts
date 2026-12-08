import * as net from 'net';
import { randomBytes } from 'crypto';

/** One static string found in the running application: a String field, or an entry of a static map. */
export interface StaticEntry {
    id: string;
    key: string;
    className: string;
    loaderId: string;
    field: string;
    mapEntry: boolean;
    mapKey: string;
    isFinal: boolean;
    truncated: boolean;
    origin: string;
    value: string | null;
}

export interface ScanResult {
    rows: StaticEntry[];
    truncated: boolean;
    classes: number;
}

export interface ScanOptions {
    scope: string;
    query: string;
    where: string;
    matchCase: boolean;
    limit: number;
    maps: boolean;
}

/** A value changed from the editor; kept so it can be reverted while the application runs. */
export interface Change {
    original: string;
    inPlace: boolean;
}

/** Line protocol shared with the agent: one message per line, fields separated by tabs, backslash escapes. */
export function join(fields: string[]): string {
    return fields
        .map(f => f.replace(/\\/g, '\\\\').replace(/\t/g, '\\t').replace(/\n/g, '\\n').replace(/\r/g, '\\r'))
        .join('\t');
}

export function split(line: string): string[] {
    const out: string[] = [];
    let current = '';
    for (let i = 0; i < line.length; i++) {
        const c = line[i];
        if (c === '\t') {
            out.push(current);
            current = '';
        } else if (c === '\\' && i + 1 < line.length) {
            const n = line[++i];
            current += n === 't' ? '\t' : n === 'n' ? '\n' : n === 'r' ? '\r' : n;
        } else {
            current += c;
        }
    }
    out.push(current);
    return out;
}

interface Pending {
    rows: StaticEntry[];
    resolve: (value: any) => void;
    reject: (error: Error) => void;
}

/** One running application: sends scan and set commands to its agent and collects the answers. */
export class AgentSession {
    readonly changes = new Map<string, Change>();
    private readonly pending = new Map<string, Pending>();
    private ids = 0;
    private closed = false;

    constructor(
        readonly id: string,
        private readonly socket: net.Socket,
        private readonly name: string,
        readonly pid: string,
        private readonly javaVersion: string,
    ) {}

    get title(): string {
        return (this.name || 'Application') + (this.pid ? `  (pid ${this.pid}, Java ${this.javaVersion})` : '');
    }

    scan(o: ScanOptions): Promise<ScanResult> {
        return this.request<ScanResult>(id =>
            ['scan', id, o.scope, o.query, o.where, o.matchCase ? '1' : '0', String(o.limit), o.maps ? '1' : '0']);
    }

    /** Changes the value; on success remembers the original so it can be reverted. */
    async set(entry: StaticEntry, value: string, inPlace: boolean): Promise<void> {
        await this.request<string>(id => ['set', id, entry.className, entry.loaderId, entry.field,
            entry.mapEntry ? 'M' : 'F', entry.mapKey, inPlace ? 'inplace' : 'assign', value]);
        const first = this.changes.get(entry.id);
        if (first && first.original === value) {
            this.changes.delete(entry.id);
        } else if (!first && entry.value !== null && entry.value !== value) {
            this.changes.set(entry.id, { original: entry.value, inPlace });
        }
    }

    /** Drops the connection; the agent goes idle and the application keeps running. It can be attached again later. */
    disconnect(): void {
        this.socket.destroy();
    }

    private request<T>(fields: (id: string) => string[]): Promise<T> {
        return new Promise<T>((resolve, reject) => {
            if (this.closed) {
                reject(new Error('The application has stopped'));
                return;
            }
            const id = String(++this.ids);
            this.pending.set(id, { rows: [], resolve, reject });
            this.socket.write(join(fields(id)) + '\n', 'utf8');
        });
    }

    handle(f: string[]): void {
        if (f.length < 2) return;
        const p = this.pending.get(f[1]);
        if (!p) return;
        switch (f[0]) {
            case 'row': {
                // row, req, class, loader, field, kind, mapKey, flags, origin, value
                if (f.length < 10) return;
                const flags = f[7];
                const mapEntry = f[5] === 'M';
                p.rows.push({
                    id: `${f[2]}@${f[3]}#${f[4]}${mapEntry ? '[' + f[6] : ''}`,
                    key: `${f[2]}.${f[4]}${mapEntry ? '[' + f[6] + ']' : ''}`,
                    className: f[2],
                    loaderId: f[3],
                    field: f[4],
                    mapEntry,
                    mapKey: f[6],
                    isFinal: flags.includes('f'),
                    truncated: flags.includes('t'),
                    origin: f[8],
                    value: flags.includes('n') ? null : f[9],
                });
                break;
            }
            case 'done':
                this.pending.delete(f[1]);
                p.resolve({ rows: p.rows, truncated: f[3] === '1', classes: f.length > 4 ? Number(f[4]) : 0 });
                break;
            case 'ok':
                this.pending.delete(f[1]);
                p.resolve(f.length > 2 ? f[2] : '');
                break;
            case 'err':
                this.pending.delete(f[1]);
                p.reject(new Error(f.length > 2 ? f[2] : 'failed'));
                break;
        }
    }

    close(): void {
        this.closed = true;
        for (const p of this.pending.values()) p.reject(new Error('The application has stopped'));
        this.pending.clear();
    }
}

/**
 * Agents of the started applications connect here. Listens on a random loopback port; a connection must start with
 * a hello line carrying the token handed to the agent on the command line.
 */
export class AgentServer {
    readonly token = randomBytes(16).toString('hex');
    readonly sessions: AgentSession[] = [];
    private server: net.Server | undefined;
    private listening: Promise<number> | undefined;
    private counter = 0;
    private disposed = false;

    constructor(private readonly changed: () => void) {}

    /** Starts listening on first use; resolves to the port. */
    port(): Promise<number> {
        if (!this.listening) {
            this.listening = new Promise<number>((resolve, reject) => {
                const server = net.createServer(socket => this.serve(socket));
                server.once('error', reject);
                server.listen(0, '127.0.0.1', () => {
                    this.server = server;
                    resolve((server.address() as net.AddressInfo).port);
                });
            });
            this.listening.catch(() => { this.listening = undefined; });
        }
        return this.listening;
    }

    private serve(socket: net.Socket): void {
        socket.setEncoding('utf8');
        let buffer = '';
        let session: AgentSession | undefined;
        socket.on('data', (chunk: string) => {
            buffer += chunk;
            let end: number;
            while ((end = buffer.indexOf('\n')) >= 0) {
                const line = buffer.substring(0, end).replace(/\r$/, '');
                buffer = buffer.substring(end + 1);
                const f = split(line);
                if (session) {
                    session.handle(f);
                } else if (f.length >= 6 && f[0] === 'hello' && f[1] === this.token) {
                    // hello, token, project, name, pid, java version
                    session = new AgentSession(String(++this.counter), socket, f[3], f[4], f[5]);
                    this.sessions.push(session);
                    this.changed();
                } else {
                    socket.destroy();
                    return;
                }
            }
        });
        const gone = () => {
            if (!session) return;
            session.close();
            const i = this.sessions.indexOf(session);
            if (i >= 0) this.sessions.splice(i, 1);
            session = undefined;
            if (!this.disposed) this.changed();
        };
        socket.on('close', gone);
        socket.on('error', gone);
    }

    dispose(): void {
        this.disposed = true;
        this.server?.close();
        // Drop the connections too: the agents go idle and the applications keep running.
        for (const s of [...this.sessions]) {
            s.close();
            s.disconnect();
        }
    }
}
