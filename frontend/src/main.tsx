// ---
// title: Settlebook 웹 콘솔 React 진입점
// description: '전역 스타일시트를 불러오고 React 19 StrictMode로 감싼 App 컴포넌트를 #root DOM 노드에 마운트한다.'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] Vite 단일 페이지 애플리케이션(Single Page Application)의 브라우저 부트스트랩 지점을
//   분리해 개발 모드 StrictMode 이중 검사와 전역 스타일 로드를 일관되게 초기화한다.
// [동작] ./styles.css를 로드하고 react-dom/client의 createRoot로 index.html의 #root 요소에
//   <StrictMode><App /></StrictMode> 트리를 렌더링한다.
// [확인] npm run build(tsc --noEmit && vite build)와 Docker 이미지 빌드(settlebook-web)로
//   컴파일과 번들 생성을 검증했다. 브라우저 런타임 마운트 및 종단 간(End-to-End) 동작은 미검증 상태다.
// [한계] 전역 오류 경계(Error Boundary)나 클라이언트 라우터를 구성하지 않으며, #root 요소가 없는
//   HTML 문서에서는 비널 단언(!)으로 인해 초기화 시점에 예외가 발생한다.

import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import "./styles.css";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>
);
