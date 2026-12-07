import { ShareService } from '../src/share.ts';

const link = process.argv[2];
const mode = process.argv[3] || 'video';
const service = new ShareService();

if (mode === 'video') {
  const result = await service.parse(link);
  console.log('share:', result.shareUrl);
  console.log('videos:', result.videos.length);
  for (const video of result.videos) {
    console.log(`  ${video.vid}  ${video.width}x${video.height} ${video.definition}`);
    console.log(`    ${video.url.slice(0, 110)}`);
    const label = new URL(video.url).searchParams.get('lr');
    console.log(`    lr=${label}  host=${new URL(video.url).hostname}`);
  }
  if (result.warnings.length) console.log('warnings:', result.warnings);
  if (process.env.DOWNLOAD === '1' && result.videos[0]) {
    const saved = await service.saveVideo(result.videos[0], 'C:/Users/EDY/AppData/Local/Temp/cg-test', (r, t) =>
      process.stdout.write(`\r  ${(r / 1048576).toFixed(1)} / ${(t / 1048576).toFixed(1)} MB`),
    );
    console.log('\n  saved:', saved.path);
  }
} else {
  const result = await service.parseImages(link);
  console.log('images:', result.images.length);
  for (const image of result.images) console.log('  ', image.url.slice(0, 120));
  if (result.warnings.length) console.log('warnings:', result.warnings);
  if (process.env.DOWNLOAD === '1' && result.images[0]) {
    const saved = await service.saveImage(result.images[0], 'C:/Users/EDY/AppData/Local/Temp/cg-test');
    console.log('  saved:', saved.path);
  }
}
