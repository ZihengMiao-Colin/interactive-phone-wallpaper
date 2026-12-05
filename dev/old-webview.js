// 在电脑的 Chromium 里大致模拟老 WebView（Chromium 84 以前）看主界面，只用于开发预览。
//
// 用法：浏览器打开 http://localhost:8766/app/src/main/assets/app/（目录页，让相对路径对上），
// 视口调成手机大小，把整段贴进控制台执行。页面会按"老 WebView 的样子"重新写一遍：
//   - CSS：去掉 inset、aspect-ratio、*-inline / *-block 和 flex 的 gap；color-mix() 失效；
//     含 :focus-visible、:has() 的规则整条作废（老版本整条规则都不认）
//   - JS：删掉 Element.replaceChildren
//   - compat.js 的检测结果强制成"都不支持"（浏览器本身是新的，自己测会说支持）
// 模拟不到的：老版本的 JS 语法和其他 API、WebGL 差异，这些靠 OldWebViewCompatTest 拦和真机看。

(async () => {
    const base = '/app/src/main/assets/';
    const strip = (css) => css
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .replace(/color-mix\(/g, 'bogus-mix(')
        .replace(/([^{}]+)\{([^{}]*)\}/g, (m, sel, body) => {
            if (/:focus-visible|:has\(/.test(sel)) return '';
            const keepGap = /\.btn-row|\.empty-state/.test(sel);   // 这两个是 grid，老版本支持 grid 的 gap
            body = body.replace(/(^|;)\s*(inset|aspect-ratio|(border|margin|padding)-(inline|block)[-a-z]*)\s*:[^;]*/g, '$1');
            if (!keepGap) body = body.replace(/(^|;)\s*(gap|row-gap|column-gap)\s*:[^;]*/g, '$1');
            return sel + '{' + body + '}';
        });
    const get = (u) => fetch(base + u, { cache: 'reload' }).then((r) => r.text());
    const [html, tokens, app, compat] = await Promise.all(
        ['app/app.html', 'ui/tokens.css', 'app/app.css', 'app/compat.css'].map(get));
    const shim = '<script>delete Element.prototype.replaceChildren;'
        + 'delete Document.prototype.replaceChildren;delete DocumentFragment.prototype.replaceChildren;</script>';
    const out = html.replace('<head>', '<head>' + shim)
        .replace('<link rel="stylesheet" href="../ui/tokens.css">',
            '<style>' + strip(tokens).replace(/url\("fonts\//g, 'url("../ui/fonts/') + '</style>')
        .replace('<link rel="stylesheet" href="app.css">', '<style>' + strip(app) + '</style>')
        .replace('<link rel="stylesheet" href="compat.css">', '<style>' + strip(compat) + '</style>')
        .replace('<script src="compat.js"></script>',
            '<script>document.documentElement.classList.add("no-flex-gap", "no-focus-visible")</script>');
    document.open();
    document.write(out);
    document.close();
})();
