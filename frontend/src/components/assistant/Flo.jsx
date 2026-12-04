import calm from '@/assets/flo/flo-calm.svg';
import hello from '@/assets/flo/flo-hello.svg';
import sorry from '@/assets/flo/flo-sorry.svg';
import think from '@/assets/flo/flo-think.svg';
import { cn } from '@/lib/cn';

const MOODS = { hello, calm, think, sorry };

/**
 * AI 비서 캐릭터 "플로". 그림은 설계의 SVG를 그대로 쓰고 움직임은 없습니다.
 * mood: hello(인사) | calm(대답·되묻기) | think(답을 만드는 중) | sorry(거절·실패·오류)
 */
export default function Flo({ mood, size = 36, className }) {
  // width/height 속성만 두면 가로 배치에서 줄 높이만큼 늘어나 그림이 가운데로 내려가므로 크기를 고정합니다.
  return (
    <img
      src={MOODS[mood]}
      alt="AI 비서 플로"
      style={{ width: size, height: size }}
      className={cn('shrink-0', className)}
    />
  );
}
