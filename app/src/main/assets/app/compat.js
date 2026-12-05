/**
 * compat.js — 老 WebView 兼容：检测几样新 CSS 支不支持，不支持就在 <html> 上加类名，compat.css 按类名补退路
 *
 * 国内不少手机（vivo 等）没有 Google Play，系统 WebView 一直停在出厂时的版本。
 * 放在 <head> 里同步执行，第一次画出来之前就加好：
 *   no-flex-gap       flex 容器的 gap（Chromium 84 起支持）
 *   no-focus-visible  :focus-visible（86 起）
 * color-mix()（111 起）在 compat.css 里直接用 @supports 判断。
 */

'use strict';

(() => {
    const root = document.documentElement;

    // 竖排的 flex 里放两个空元素、行间距 1px：支持 flex gap 时总高度正好是 1
    const probe = document.createElement('div');
    probe.style.cssText = 'display:flex;flex-direction:column;row-gap:1px;position:absolute;visibility:hidden';
    probe.appendChild(document.createElement('div'));
    probe.appendChild(document.createElement('div'));
    root.appendChild(probe);
    if (probe.scrollHeight !== 1) root.classList.add('no-flex-gap');
    root.removeChild(probe);

    // 不认识的伪类会让选择器整个报错
    try {
        document.querySelector(':focus-visible');
    } catch (e) {
        root.classList.add('no-focus-visible');
    }
})();
