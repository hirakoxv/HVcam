import Java from 'frida-java-bridge';

'use strict';
/*
 * HVcam Frida hook script.
 *
 * Injected into the target app process by frida-inject (started as root
 * from the HVcam app, no LSPosed involved). It replaces the camera feed
 * with a looping local video, mirroring the behaviour of the old Java
 * hook: session outputs are redirected to a virtual surface, the video
 * is played into the real preview surfaces with MediaPlayer, and video
 * frames are decoded into ImageReader surfaces with MediaCodec.
 *
 * Configuration is read from DCIM/Camera1/hvcam_config.properties.
 */

var CFG = {
    width: 1280,
    height: 720,
    audio: false,
    enabled: true,
    videoPath: '/storage/emulated/0/DCIM/Camera1/virtual.mp4'
};

function log(msg) {
    console.log('[HVcam] ' + msg);
}

function loadCfg() {
    try {
        var Properties = Java.use('java.util.Properties');
        var FileInputStream = Java.use('java.io.FileInputStream');
        var p = Properties.$new();
        var fis = FileInputStream.$new('/storage/emulated/0/DCIM/Camera1/hvcam_config.properties');
        p.load(fis);
        fis.close();
        function gi(key, dflt) {
            var v = p.getProperty(key);
            var n = v === null ? NaN : parseInt(String(v), 10);
            return isNaN(n) || n <= 0 ? dflt : n;
        }
        function gb(key, dflt) {
            var v = p.getProperty(key);
            return v === null ? dflt : String(v) === 'true';
        }
        CFG.width = gi('res_width', CFG.width);
        CFG.height = gi('res_height', CFG.height);
        CFG.audio = gb('audio_enabled', CFG.audio);
        CFG.enabled = gb('module_enabled', CFG.enabled);
        var vp = p.getProperty('video_path');
        if (vp !== null && String(vp).length > 0) {
            CFG.videoPath = String(vp);
        }
    } catch (e) {
        log('config load failed: ' + e);
    }
}

var virtualSurface = null;
var previewSurfaces = [];
var readerSurfaces = [];
var playingSurfaces = [];
var players = [];
var decodersStarted = {};
var onPreparedListener = null;

function getVirtualSurface() {
    if (virtualSurface === null) {
        var ST = Java.use('android.graphics.SurfaceTexture');
        var S = Java.use('android.view.Surface');
        virtualSurface = S.$new(ST.$new(15));
    }
    return virtualSurface;
}

function newSurfaceList() {
    var ArrayList = Java.use('java.util.ArrayList');
    var list = ArrayList.$new();
    list.add(getVirtualSurface());
    return list;
}

function newOutputList() {
    var OC = Java.use('android.hardware.camera2.params.OutputConfiguration');
    var ArrayList = Java.use('java.util.ArrayList');
    var list = ArrayList.$new();
    list.add(OC.$new(getVirtualSurface()));
    return list;
}

function newSessionConfig(orig) {
    var SC = Java.use('android.hardware.camera2.params.SessionConfiguration');
    return SC.$new(orig.getSessionType(), newOutputList(), orig.getExecutor(), orig.getStateCallback());
}

function callOv(ov, recv, args) {
    switch (args.length) {
        case 0: return ov.call(recv);
        case 1: return ov.call(recv, args[0]);
        case 2: return ov.call(recv, args[0], args[1]);
        case 3: return ov.call(recv, args[0], args[1], args[2]);
        case 4: return ov.call(recv, args[0], args[1], args[2], args[3]);
        default: return ov.call(recv, args[0], args[1], args[2], args[3], args[4]);
    }
}

function containsSurface(list, surf) {
    for (var i = 0; i < list.length; i++) {
        try {
            if (list[i].equals(surf)) return true;
        } catch (e) {}
    }
    return false;
}

function recordSurface(surf) {
    if (surf === null) return;
    try {
        if (surf.equals(getVirtualSurface())) return;
    } catch (e) {}
    var isPreview = true;
    try {
        isPreview = String(surf.toString()).indexOf('Surface(name=null)') === -1;
    } catch (e) {}
    if (isPreview) {
        if (!containsSurface(previewSurfaces, surf)) previewSurfaces.push(surf);
    } else {
        if (!containsSurface(readerSurfaces, surf)) readerSurfaces.push(surf);
    }
    log('target surface recorded preview=' + isPreview + ' ' + surf);
}

function getOnPreparedListener() {
    if (onPreparedListener !== null) return onPreparedListener;
    var Listener = Java.registerClass({
        name: 'hvcam.MediaPlayerPreparedListener',
        implements: [Java.use('android.media.MediaPlayer$OnPreparedListener')],
        methods: {
            onPrepared: function (mp) {
                try { mp.start(); } catch (e) { log('player start failed: ' + e); }
            }
        }
    });
    onPreparedListener = Listener.$new();
    return onPreparedListener;
}

function playToSurface(surface) {
    if (surface === null || containsSurface(playingSurfaces, surface)) return;
    playingSurfaces.push(surface);
    try {
        var MediaPlayer = Java.use('android.media.MediaPlayer');
        var mp = MediaPlayer.$new();
        mp.setSurface(surface);
        if (!CFG.audio) mp.setVolume(0, 0);
        mp.setLooping(true);
        mp.setOnPreparedListener(getOnPreparedListener());
        mp.setDataSource(CFG.videoPath);
        mp.prepareAsync();
        players.push(mp);
        log('playing video to preview surface: ' + surface);
    } catch (e) {
        log('playToSurface failed: ' + e);
    }
}

function sleepJava(ms) {
    var Thread = Java.use('java.lang.Thread');
    try {
        Thread.sleep.overload('long').call(null, Math.floor(ms));
        return;
    } catch (e) {}
    try { Thread.sleep(Math.floor(ms)); } catch (e) {}
}

function decodeLoop(surface) {
    var Extractor = Java.use('android.media.MediaExtractor');
    var MediaCodec = Java.use('android.media.MediaCodec');
    var MediaFormat = Java.use('android.media.MediaFormat');
    var BufferInfo = Java.use('android.media.MediaCodec$BufferInfo');
    var ex = null;
    var dec = null;
    try {
        ex = Extractor.$new();
        ex.setDataSource(CFG.videoPath);
        var track = -1;
        var mime = null;
        var fmt = null;
        for (var i = 0; i < ex.getTrackCount(); i++) {
            var f = ex.getTrackFormat(i);
            var m = String(f.getString(MediaFormat.KEY_MIME.value));
            if (m.indexOf('video/') === 0) { track = i; mime = m; fmt = f; break; }
        }
        if (track < 0) { log('decoder: no video track'); return; }
        ex.selectTrack(track);
        dec = MediaCodec.createDecoderByType(mime);
        dec.configure(fmt, surface, null, 0);
        dec.start();
        var info = BufferInfo.$new();
        var sawInputEos = false;
        var first = true;
        var startWhen = 0;
        log('decoder started for reader surface');
        while (true) {
            if (!sawInputEos) {
                var inIdx = dec.dequeueInputBuffer(10000);
                if (inIdx >= 0) {
                    var inBuf = dec.getInputBuffer(inIdx);
                    var size = ex.readSampleData(inBuf, 0);
                    if (size < 0) {
                        dec.queueInputBuffer(inIdx, 0, 0, 0, 4);
                        sawInputEos = true;
                    } else {
                        dec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            var outIdx = dec.dequeueOutputBuffer(info, 10000);
            if (outIdx >= 0) {
                var flags = info.flags.value;
                var isEos = (flags & 4) !== 0;
                if (info.size.value !== 0) {
                    if (first) { first = false; startWhen = Date.now(); }
                    dec.releaseOutputBuffer(outIdx, true);
                    var sleepMs = (info.presentationTimeUs.value / 1000) - (Date.now() - startWhen);
                    if (sleepMs > 0) sleepJava(Math.min(sleepMs, 100));
                } else {
                    dec.releaseOutputBuffer(outIdx, false);
                }
                if (isEos) {
                    try { dec.flush(); } catch (e) {}
                    try { ex.seekTo(0, 0); } catch (e) {}
                    sawInputEos = false;
                    first = true;
                }
            }
        }
    } catch (e) {
        log('decoder failed: ' + e);
    }
}

var decodeRunnableClass = null;
function startDecoderFor(surface) {
    var key;
    try { key = String(surface.hashCode()); } catch (e) { return; }
    if (decodersStarted[key]) return;
    decodersStarted[key] = true;
    try {
        if (decodeRunnableClass === null) {
            decodeRunnableClass = Java.registerClass({
                name: 'hvcam.DecodeRunnable',
                implements: [Java.use('java.lang.Runnable')],
                fields: { surf: 'android.view.Surface' },
                methods: {
                    run: function () { decodeLoop(this.surf.value); }
                }
            });
        }
        var inst = decodeRunnableClass.$new();
        inst.surf.value = surface;
        Java.use('java.lang.Thread').$new(inst).start();
    } catch (e) {
        log('startDecoder failed: ' + e);
    }
}

function onBuild() {
    for (var i = 0; i < previewSurfaces.length; i++) playToSurface(previewSurfaces[i]);
    for (var j = 0; j < readerSurfaces.length; j++) startDecoderFor(readerSurfaces[j]);
}

function hookSessionMethod(Impl, name, kind) {
    var method;
    try { method = Impl[name]; } catch (e) { return; }
    if (!method || !method.overloads) return;
    method.overloads.forEach(function (ov) {
        var sig = ov.argumentTypes.map(function (t) { return t.className; }).join(',');
        log('session hook ' + name + '(' + sig + ')');
        ov.implementation = function () {
            var args = [];
            for (var i = 0; i < arguments.length; i++) {
                var t = ov.argumentTypes[i].className;
                if (t === 'java.util.List') {
                    args.push(kind === 'output' ? newOutputList() : newSurfaceList());
                } else if (t === 'android.hardware.camera2.params.SessionConfiguration') {
                    args.push(newSessionConfig(arguments[i]));
                } else {
                    args.push(arguments[i]);
                }
            }
            return callOv(ov, this, args);
        };
    });
}

function installCamera2() {
    // StreamConfigurationMap: offer the configured size first.
    try {
        var SCM = Java.use('android.hardware.camera2.params.StreamConfigurationMap');
        var ov = SCM.getOutputSizes.overload('int');
        ov.implementation = function (format) {
            var arr = ov.call(this, format);
            try {
                var Size = Java.use('android.util.Size');
                var list = [];
                var found = false;
                for (var i = 0; i < arr.length; i++) {
                    var s = arr[i];
                    list.push(s);
                    if (s.getWidth() === CFG.width && s.getHeight() === CFG.height) found = true;
                }
                if (!found) list.unshift(Size.$new(CFG.width, CFG.height));
                return Java.array('android.util.Size', list);
            } catch (e) {
                log('getOutputSizes failed: ' + e);
                return arr;
            }
        };
        log('hooked StreamConfigurationMap.getOutputSizes');
    } catch (e) { log('StreamConfigurationMap hook failed: ' + e); }

    // CaptureRequest.Builder.addTarget: record real surfaces, substitute virtual.
    try {
        var Builder = Java.use('android.hardware.camera2.CaptureRequest$Builder');
        var at = Builder.addTarget.overload('android.view.Surface');
        at.implementation = function (surface) {
            if (surface === null) return at.call(this, surface);
            try {
                if (surface.equals(getVirtualSurface())) return at.call(this, surface);
            } catch (e) {}
            recordSurface(surface);
            return at.call(this, getVirtualSurface());
        };
        var rt = Builder.removeTarget.overload('android.view.Surface');
        rt.implementation = function (surface) {
            if (surface !== null) {
                previewSurfaces = previewSurfaces.filter(function (s) { return !s.equals(surface); });
                readerSurfaces = readerSurfaces.filter(function (s) { return !s.equals(surface); });
            }
            return rt.call(this, surface);
        };
        var buildOv = Builder.build.overload();
        buildOv.implementation = function () {
            var result = buildOv.call(this);
            try { onBuild(); } catch (e) { log('onBuild failed: ' + e); }
            return result;
        };
        log('hooked CaptureRequest.Builder');
    } catch (e) { log('CaptureRequest.Builder hook failed: ' + e); }

    // CameraManager.openCamera: refresh config on each open.
    try {
        var CM = Java.use('android.hardware.camera2.CameraManager');
        CM.openCamera.overloads.forEach(function (ov) {
            var origImpl = ov.implementation;
            ov.implementation = function () {
                loadCfg();
                return callOv(ov, this, Array.prototype.slice.call(arguments));
            };
            void origImpl;
        });
        log('hooked CameraManager.openCamera');
    } catch (e) { log('CameraManager hook failed: ' + e); }

    // CameraDeviceImpl session creation: redirect outputs to the virtual surface.
    try {
        var Impl = Java.use('android.hardware.camera2.impl.CameraDeviceImpl');
        hookSessionMethod(Impl, 'createCaptureSession', 'surface');
        hookSessionMethod(Impl, 'createCaptureSessionByOutputConfigurations', 'output');
        hookSessionMethod(Impl, 'createConstrainedHighSpeedCaptureSession', 'surface');
        hookSessionMethod(Impl, 'createReprocessableCaptureSession', 'surface');
        hookSessionMethod(Impl, 'createReprocessableCaptureSessionByConfigurations', 'output');
    } catch (e) { log('CameraDeviceImpl hook failed: ' + e); }

    // ImageReader: log requested sizes (frames are fed by the decoder above).
    try {
        var IR = Java.use('android.media.ImageReader');
        IR.newInstance.overloads.forEach(function (ov) {
            ov.implementation = function () {
                log('ImageReader ' + arguments[0] + 'x' + arguments[1] + ' fmt=' + arguments[2]);
                return callOv(ov, null, Array.prototype.slice.call(arguments));
            };
        });
        log('hooked ImageReader.newInstance');
    } catch (e) { log('ImageReader hook failed: ' + e); }
}

function installCamera1() {
    try {
        // Loading the outer Camera class first ensures the nested
        // Parameters class is resolvable in this process.
        Java.use('android.hardware.Camera');
        var Params = Java.use('android.hardware.Camera$Parameters');
        var listOv = Params.getPreviewSizeList.overload();
        listOv.implementation = function () {
            var list = listOv.call(this);
            try {
                if (list !== null && list.size() > 0) {
                    var made = null;
                    try {
                        var cam = this.mCamera.value;
                        var SizeCls = Java.use('android.hardware.Camera$Size');
                        try { made = SizeCls.$new(cam, CFG.width, CFG.height); }
                        catch (e1) { made = SizeCls.$new(CFG.width, CFG.height); }
                    } catch (e) {}
                    if (made !== null) {
                        var found = false;
                        for (var i = 0; i < list.size(); i++) {
                            var s = list.get(i);
                            if (s.width.value === CFG.width && s.height.value === CFG.height) { found = true; break; }
                        }
                        if (!found) list.add(0, made);
                    } else {
                        var first = list.get(0);
                        first.width.value = CFG.width;
                        first.height.value = CFG.height;
                    }
                }
            } catch (e) { log('getPreviewSizeList spoof failed: ' + e); }
            return list;
        };
        log('hooked Camera.Parameters.getPreviewSizeList');
    } catch (e) { log('Camera.Parameters hook failed: ' + e); }

    try {
        var Camera = Java.use('android.hardware.Camera');
        var fakeTex = null;
        var realTex = null;
        var stOv = Camera.setPreviewTexture.overload('android.graphics.SurfaceTexture');
        stOv.implementation = function (st) {
            if (st === null) return stOv.call(this, st);
            try {
                if (fakeTex !== null && st.equals(fakeTex)) return stOv.call(this, st);
            } catch (e) {}
            realTex = st;
            if (fakeTex === null) {
                fakeTex = Java.use('android.graphics.SurfaceTexture').$new(10);
            }
            return stOv.call(this, fakeTex);
        };
        var startOv = Camera.startPreview.overload();
        startOv.implementation = function () {
            var r = startOv.call(this);
            try {
                if (realTex !== null) {
                    playToSurface(Java.use('android.view.Surface').$new(realTex));
                }
            } catch (e) { log('startPreview play failed: ' + e); }
            return r;
        };
        log('hooked Camera1 preview');
    } catch (e) { log('Camera1 hook failed: ' + e); }
}

// Deferred: calling Java.perform synchronously during script load can
// block frida-inject's loading handshake on some Android builds. Let the
// script finish loading first, then enter the Java VM from a timer.
setTimeout(function () {
    Java.perform(function () {
        loadCfg();
        if (!CFG.enabled) {
            log('module disabled in config, hooks not installed');
            return;
        }
        installCamera2();
        installCamera1();
        log('hooks installed res=' + CFG.width + 'x' + CFG.height + ' video=' + CFG.videoPath);
    });
}, 500);
