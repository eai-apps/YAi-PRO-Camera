import * as fs from 'fs';
import * as path from 'path';
import * as ts from 'typescript';

/** Every Russian text a person can see: from the screens and from the engine's own messages. */
export function texts(): string[] {
    const root = path.join(__dirname, '../..'), found = new Set<string>();
    const walk = (dir: string): string[] => fs.readdirSync(dir, { withFileTypes: true }).flatMap(e => e.isDirectory() ? (e.name === '__tests__' ? [] : walk(path.join(dir, e.name))) : [path.join(dir, e.name)]);
    for (const file of [...walk(path.join(root, 'src')), path.join(root, 'App.tsx')].filter(f => /\.tsx?$/.test(f) && !/words\.ts$/.test(f))) {
        const visit = (n: ts.Node) => { if (ts.isStringLiteral(n) || ts.isNoSubstitutionTemplateLiteral(n) || ts.isJsxText(n)) { const t = n.text.trim(); if (/[А-Яа-яЁё]/.test(t)) found.add(t); } ts.forEachChild(n, visit); };
        visit(ts.createSourceFile(file, fs.readFileSync(file, 'utf8'), ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX));
    }
    for (const file of walk(path.join(root, 'modules/pro-engine')).filter(f => /\.(kt|swift)$/.test(f))) for (const m of fs.readFileSync(file, 'utf8').matchAll(/"([^"\\$\n]*[А-Яа-яЁё][^"\\$\n]*)"/g)) found.add(m[1].trim());
    return [...found];
}
