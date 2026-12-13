package com.sakib.mymoviehouse.embed

internal const val SNIFFER_JS = """
(function(){
  if (window.__mmhSnifferInstalled) return;
  window.__mmhSnifferInstalled = true;
  window.__mmhSniffed = window.__mmhSniffed || [];
  function absolute(value) { try { return new URL(value, document.baseURI).href; } catch (_) { return ''; } }
  function mediaType(url, contentType) {
    var u = (url || '').toLowerCase().split(/[?#]/)[0], c = (contentType || '').toLowerCase();
    if (['.mp4', '.m3u8', '.webm', '.mkv', '.m4v', '.mov'].some(function(ext){ return u.endsWith(ext); }) || c.indexOf('video/') === 0 || c.indexOf('application/vnd.apple.mpegurl') >= 0 || c.indexOf('application/x-mpegurl') >= 0) return 'video';
    if (['.mp3', '.m4a', '.aac', '.ogg', '.wav'].some(function(ext){ return u.endsWith(ext); }) || c.indexOf('audio/') === 0) return 'audio';
    return '';
  }
  function add(value, contentType, embed) {
    var url = absolute(value); if (!url || !/^https?:/i.test(url)) return;
    var kind = mediaType(url, contentType) || (embed ? 'embed' : ''); if (!kind) return;
    if (!window.__mmhSniffed.some(function(x){ return x.url === url; })) window.__mmhSniffed.push({url:url, kind:kind});
  }
  function scan() {
    document.querySelectorAll('video, audio, source').forEach(function(el){ add(el.currentSrc || el.src, el.type, false); });
    document.querySelectorAll('iframe, embed').forEach(function(el){
      var src = el.src || el.getAttribute('src'); if (src) add(src, '', true);
      try { if (el.contentDocument) el.contentDocument.querySelectorAll('video,audio,source').forEach(function(m){ add(m.currentSrc || m.src, m.type, false); }); } catch (_) {}
    });
  }
  var originalFetch = window.fetch;
  if (originalFetch) window.fetch = function(){
    var input = arguments[0], url = typeof input === 'string' ? input : input && input.url;
    return originalFetch.apply(this, arguments).then(function(response){ add(url, response.headers.get('content-type'), false); return response; });
  };
  var originalOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url){ this.__mmhUrl = url; return originalOpen.apply(this, arguments); };
  var originalSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function(){
    this.addEventListener('load', function(){ try { add(this.responseURL || this.__mmhUrl, this.getResponseHeader('content-type'), false); } catch (_) {} });
    return originalSend.apply(this, arguments);
  };
  scan();
  new MutationObserver(scan).observe(document.documentElement, {childList:true, subtree:true, attributes:true, attributeFilter:['src']});
})();
"""
