# 기여 규칙

## 흐름

1. `develop`에서 작업 브랜치를 만듭니다.
2. PR을 엽니다. 대상은 `develop`이고, `main` 반영도 PR로 합니다.
3. CI(`.github/workflows/ci.yml`)가 통과해야 합니다.
4. GitHub에서 PR을 병합합니다. 로컬에서 병합해 `develop`·`main`에 직접 push하지 않습니다.

## 커밋 메시지

`종류(범위): 요약` 형식으로 씁니다. 종류와 범위만 영어, 요약은 한국어입니다.

```
fix(api): 교착·잠금 대기 초과를 409 재시도 안내로 응답
```

종류: `feat`, `fix`, `perf`, `refactor`, `test`, `docs`, `style`, `ci`, `chore`

## PR 본문

다음 순서로 씁니다.

1. **왜** — 어떤 문제나 필요 때문인지
2. **무엇** — 바꾼 내용
3. **검증** — 실행한 테스트와 수치. 실행하지 못한 것도 적습니다.
4. **리뷰 포인트** — 판단이 갈릴 수 있거나 특히 봐야 할 곳

## 로컬 확인

필요한 도구: Java 17, Node 20, Docker

백엔드 (UTC 기준):

```bash
cd backend && ./mvnw -Duser.timezone=UTC test
```

Docker가 꺼져 있으면 DB 테스트가 실패하지 않고 skipped로 표시되므로, skipped 수를 확인합니다.

프런트:

```bash
cd frontend && npm ci && npm run lint && npm run build
```

## AI 도구

AI 도구로 만든 변경도 같은 테스트·리뷰 기준을 통과해야 합니다.

## 코드 규칙

[코딩 규칙](backend/md/00-coding-convention.md)을 따릅니다. 12·13장(브랜치·PR·파일 소유권)은 팀 단계의 기록이며, 지금의 흐름은 이 문서가 기준입니다.
