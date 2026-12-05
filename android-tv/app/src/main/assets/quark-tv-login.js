(function () {
    if (location.protocol !== 'https:' || location.host !== 'pan.quark.cn') return;
    var id = 'my-cinema-tv-login-style';
    if (document.getElementById(id)) return;

    var attribute = 'data-cinema-tv-login';
    var page = 'html[' + attribute + ']';
    var layout = page + ' #responsive';
    var hero = layout + ' > .first-screen';
    var right = hero + ' > .right';
    var style = document.createElement('style');
    style.id = id;
    style.textContent = [
        page + ',' + page + ' body{min-width:0!important;margin:0!important;overflow-x:hidden!important}',
        page + ' body{height:auto!important;background:#f4f6fb!important}',
        page + ' [class*="HomeLayout--background-image--"],' + layout + ' > :not(.first-screen),' +
            hero + ' > .left{display:none!important}',
        layout + '{width:100%!important;min-width:0!important;height:auto!important;' +
            '-webkit-transform:none!important;transform:none!important}',
        hero + '{display:block!important;box-sizing:border-box!important;width:100%!important;' +
            'height:auto!important;margin:0!important;padding:8px 12px!important;white-space:normal!important;' +
            '-webkit-transform:none!important;transform:none!important}',
        right + '{display:block!important;width:100%!important;height:auto!important;' +
            'position:static!important;pointer-events:auto!important}',
        right + ' [class*="LoginComponent--modal--"]{max-width:100%!important;margin:0 auto!important}',
        right + ' .scan-area:hover .qrcode-display{-webkit-transform:none!important;transform:none!important}',
        right + ' .qr-useage-icon{display:none!important}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(style);

    function update() {
        // The site mounts its login card asynchronously. Leave unrelated pages in their own layout.
        var card = document.querySelector('#responsive > .first-screen > .right [class*="LoginComponent--modal--"]');
        var root = document.documentElement;
        if (card && !root.hasAttribute(attribute)) root.setAttribute(attribute, '');
        else if (!card && root.hasAttribute(attribute)) root.removeAttribute(attribute);
    }

    update();
    if (window.MutationObserver) new MutationObserver(update).observe(document.documentElement, {
        childList: true, subtree: true
    });
}());
