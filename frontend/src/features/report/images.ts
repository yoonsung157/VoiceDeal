/**
 * 오류 신고에 붙일 사진을 브라우저에서 줄여 보낸다. 긴 변 1600px, WebP(안 되면 JPEG)로 다시 그려 서버 한도(장마다 1.5MB) 안에 맞춘다.
 * 다시 그리면서 위치 정보(EXIF) 같은 사진 속 부가 정보도 빠진다.
 */
export const MAX_IMAGES = 3;
export const MAX_IMAGE_BYTES = 1_572_864;
const SIDES = [1600, 1200, 900];
const QUALITIES = [0.82, 0.7, 0.55];

export interface ReportImage { mimeType: string; data: string; bytes: number }

/** 붙일 수 있는지 미리 거른다. 문제가 없으면 null. */
export function imageProblem(count: number, file: { type: string }): string | null {
  if (count >= MAX_IMAGES) return `사진은 ${MAX_IMAGES}장까지 붙일 수 있어요.`;
  if (!file.type.startsWith('image/')) return '사진 파일만 붙일 수 있어요.';
  return null;
}

/** data URL의 실제 바이트 수(Base64 길이로 계산). */
export const dataUrlBytes = (dataUrl: string) => {
  const base64 = dataUrl.slice(dataUrl.indexOf(',') + 1);
  return Math.floor(base64.length * 3 / 4) - (base64.endsWith('==') ? 2 : base64.endsWith('=') ? 1 : 0);
};

const toDataUrl = (blob: Blob) => new Promise<string>((resolve, reject) => {
  const reader = new FileReader();
  reader.onload = () => resolve(String(reader.result));
  reader.onerror = () => reject(reader.error ?? new Error('read failed'));
  reader.readAsDataURL(blob);
});

/** 사진을 줄여 신고에 붙일 모양으로 바꾼다. 한도 안으로 줄이지 못하면 오류. */
export async function shrinkImage(file: Blob): Promise<ReportImage> {
  const bitmap = await createImageBitmap(file);
  try {
    for (const side of SIDES) {
      const scale = Math.min(1, side / Math.max(bitmap.width, bitmap.height));
      const canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.round(bitmap.width * scale));
      canvas.height = Math.max(1, Math.round(bitmap.height * scale));
      canvas.getContext('2d')?.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
      for (const quality of QUALITIES) {
        for (const type of ['image/webp', 'image/jpeg']) {
          const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, type, quality));
          // 브라우저가 WebP를 못 만들면 PNG를 돌려주므로 요청한 형식일 때만 쓴다.
          if (!blob || blob.type !== type || blob.size > MAX_IMAGE_BYTES) continue;
          const data = await toDataUrl(blob);
          return { mimeType: type, data, bytes: dataUrlBytes(data) };
        }
      }
    }
  } finally {
    bitmap.close();
  }
  throw new Error('사진이 너무 커서 줄이지 못했어요. 다른 사진을 골라 주세요.');
}
