import * as vscode from 'vscode';
import * as fs from 'fs';
import * as path from 'path';
import { execFile } from 'child_process';

const HELPER = 'com.optona.staticvalues.agent.Attach';

/** A running Java process of the current user. */
export interface Jvm {
    pid: string;
    displayName: string;
}

interface Run {
    code: number;
    stdout: string;
    stderr: string;
}

function run(java: string, args: string[]): Promise<Run> {
    return new Promise(resolve => {
        execFile(java, args, { timeout: 30000, windowsHide: true }, (error, stdout, stderr) => {
            const code = error ? (typeof (error as any).code === 'number' ? (error as any).code : -1) : 0;
            resolve({ code, stdout: String(stdout), stderr: String(stderr) || (error && code === -1 ? error.message : '') });
        });
    });
}

/**
 * Java executables to try, best first. Attaching needs a JDK (the Attach API), so the setting, the JDKs configured
 * for the Java extension and JAVA_HOME come before whatever "java" is on the PATH.
 */
function candidates(): string[] {
    const exe = process.platform === 'win32' ? 'java.exe' : 'java';
    const homes: (string | undefined)[] = [
        vscode.workspace.getConfiguration('staticValues').get<string>('javaHome'),
        vscode.workspace.getConfiguration('java').get<string>('jdt.ls.java.home'),
    ];
    const runtimes = vscode.workspace.getConfiguration('java').get<{ path?: string; default?: boolean }[]>('configuration.runtimes') ?? [];
    for (const r of [...runtimes].sort((a, b) => Number(!!b.default) - Number(!!a.default))) homes.push(r.path);
    homes.push(process.env.JAVA_HOME, process.env.JDK_HOME);

    const result: string[] = [];
    for (const home of homes) {
        if (!home) continue;
        const java = path.join(home, 'bin', exe);
        if (fs.existsSync(java) && !result.includes(java)) result.push(java);
    }
    result.push('java');
    return result;
}

let working: string | undefined;

/** Runs the helper of the agent jar on the first Java that has the Attach API. */
async function helper(agentJar: string, args: string[]): Promise<Run> {
    let last: Run = { code: -1, stdout: '', stderr: 'No Java was found.' };
    for (const java of working ? [working] : candidates()) {
        const result = await run(java, ['-cp', agentJar, HELPER, ...args]);
        // 2: this runtime has no Attach API; -1: it could not be started. Anything else is the answer.
        if (result.code !== 2 && result.code !== -1) {
            working = java;
            return result;
        }
        last = result;
    }
    working = undefined;
    throw new Error('Attaching needs a JDK (Java 9 or newer). Set "staticValues.javaHome" to one. '
        + (last.stderr.trim() ? `Last answer: ${last.stderr.trim()}` : ''));
}

/** The Java processes that can be attached to, without the ones in `attached`. */
export async function listJvms(agentJar: string, attached: Set<string>): Promise<Jvm[]> {
    const result = await helper(agentJar, ['list']);
    if (result.code !== 0) throw new Error(result.stderr.trim() || 'Could not list the Java processes.');
    const jvms: Jvm[] = [];
    for (const line of result.stdout.split(/\r?\n/)) {
        const tab = line.indexOf('\t');
        if (tab <= 0) continue;
        const pid = line.substring(0, tab).trim();
        if (!attached.has(pid)) jvms.push({ pid, displayName: line.substring(tab + 1).trim() });
    }
    jvms.sort((a, b) => Number(!a.displayName) - Number(!b.displayName) || a.displayName.localeCompare(b.displayName));
    return jvms;
}

/** The main class without its package and arguments: "org.apache.catalina.startup.Bootstrap start" gives "Bootstrap". */
export function shortName(jvm: Jvm): string {
    let main = jvm.displayName.trim().split(/\s+/)[0] ?? '';
    main = main.replace(/\\/g, '/');
    main = main.substring(main.lastIndexOf('/') + 1);
    if (!main.endsWith('.jar')) main = main.substring(main.lastIndexOf('.') + 1);
    return (main || 'Application').replace(/[^A-Za-z0-9_.-]/g, '_');
}

/** Loads the agent into the process; it then connects to the server like a started application. */
export async function attachTo(agentJar: string, jvm: Jvm, options: string): Promise<void> {
    const result = await helper(agentJar, ['attach', jvm.pid, agentJar, options]);
    if (result.code !== 0) {
        const reason = result.stderr.trim();
        throw new Error((reason ? reason.replace(/\.?$/, '.') : 'The agent could not be loaded.')
            + ' The application must run as the same user on a HotSpot JVM that allows attaching.');
    }
}
