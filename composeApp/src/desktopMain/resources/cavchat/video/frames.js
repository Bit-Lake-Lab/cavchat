// Stills of a video with macOS's own AVFoundation, run by osascript (JavaScript for Automation).
// Arguments: video, output folder, max side, every ms, max stills.
// Prints one JSON object: {"duration_ms": N, "frames": [{"at_ms": T, "file": "..."}]}
ObjC.import('Foundation');
$.NSBundle.bundleWithPath('/System/Library/Frameworks/AVFoundation.framework').load;
$.NSBundle.bundleWithPath('/System/Library/Frameworks/AppKit.framework').load;
ObjC.import('AVFoundation'); ObjC.import('CoreMedia'); ObjC.import('AppKit');
function run(argv) {
  var asset = $.NSClassFromString('AVURLAsset').alloc.initWithURLOptions($.NSURL.fileURLWithPath(argv[0]), $());
  var durMs = Math.round($.CMTimeGetSeconds(asset.duration) * 1000);
  var side = parseInt(argv[2]), every = parseInt(argv[3]), max = parseInt(argv[4]);
  var gen = $.NSClassFromString('AVAssetImageGenerator').assetImageGeneratorWithAsset(asset);
  gen.appliesPreferredTrackTransform = true;
  gen.maximumSize = {width: side, height: side};
  var step = Math.max(every, Math.ceil(durMs / max));
  var times = [];
  for (var t = Math.floor(step / 2); t < durMs && times.length < max; t += step) times.push(t);
  if (times.length == 0) times.push(Math.floor(durMs / 2));
  var frames = [];
  for (var i = 0; i < times.length; i++) {
    var cg = gen.copyCGImageAtTimeActualTimeError($.CMTimeMakeWithSeconds(times[i] / 1000, 600), null, null);
    if (!cg) continue;
    var rep = $.NSBitmapImageRep.alloc.initWithCGImage(cg);
    var data = rep.representationUsingTypeProperties($.NSBitmapImageFileTypeJPEG, $({NSImageCompressionFactor: 0.85}));
    var file = argv[1] + '/f' + i + '.jpg';
    if (data.writeToFileAtomically(file, true)) frames.push({at_ms: times[i], file: file});
  }
  return JSON.stringify({duration_ms: durMs, frames: frames});
}
