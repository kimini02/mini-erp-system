/** 서버 에러 응답 { success: false, error: { code, message } } 에서 표시할 메시지를 꺼냅니다. */
export function getErrorMessage(error, fallback = '요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.') {
  const body = error?.response?.data;
  // 시연에서 막아 둔 기능은 일반 오류가 아니라 "막아 둔 이유"와 함께 안내합니다.
  if (body?.error?.code === 'DEMO_BLOCKED') {
    const reason = body.error.details?.reason;
    return `시연에서는 막아 둔 기능이에요${reason ? ` (${reason})` : ''}`;
  }
  return body?.error?.message || body?.message || fallback;
}

export function isDemoBlocked(error) {
  return error?.response?.data?.error?.code === 'DEMO_BLOCKED';
}

export function getErrorCode(error) {
  return error?.response?.data?.error?.code || null;
}
