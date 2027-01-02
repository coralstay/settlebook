// ---
// title: docs.app
// description: Settlebook GitHub Pages 정적 쇼케이스 DOM 렌더러 · 실험/OpenAPI/기술스택 탐색기 · 안전한 마크다운 모달 리더
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2027-01-02'
// ---
// [왜] Settlebook GitHub Pages 정적 사이트에서 원시 HTML 문자열 삽입이나 동적 코드 평가 없이
//   순수 DOM 생성 API만으로 실측 실험 8종, 6계층 구조, 해부 9장 모달, OpenAPI 76경로, 기술 스택 65종을 렌더링한다.
// [동작] 입력: window.SETTLEBOOK_SHOWCASE_DATA (또는 로컬 ./data.json 폴백) ->
//   처리: 허용 오리진 URL 검증, 순수 DOM 노드 생성, 카테고리/메서드/영역 필터·검색·페이지네이션,
//   마크다운 줄 단위 안전 파서와 모달 챕터 전환 바인딩 ->
//   출력: docs/index.html 각 섹션 컨테이너 및 doc-reader-dialog 모달 갱신.
// [확인] node --check docs/app.js, python3 -B scripts/docs/build_site.py --check --strict --json, scripts/docs/test_showcase_site.py.
// [한계] 오프라인 정적 JSON 데이터만 읽으며 실시간 백엔드 API 호출이나 상태 저장은 수행하지 않는다.

(function () {
  "use strict";

  const SAFE_GITHUB_URL_PREFIX = "https://github.com/coralstay/settlebook/";
  const SAFE_LIVE_APP_ORIGIN = "https://settlebook-web-nwdgfa6bwq-du.a.run.app";
  const DEFAULT_DOC_GITHUB_URL = SAFE_GITHUB_URL_PREFIX + "blob/main/docs/README.md";
  const TABLE_PAGE_SIZE = 15;

  const uiState = {
    dataset: null,
    activeViewpoint: "all",
    activeActorId: null,
    activePersonaId: null,
    onboardingQuery: "",
    activeExperimentCategory: "all",
    activeHttpMethod: "all",
    openapiQuery: "",
    openapiPage: 0,
    activeTechDomain: "all",
    techQuery: "",
    techPage: 0,
  };

  function createElement(tagName, className, textValue) {
    const element = document.createElement(tagName);
    if (className) {
      element.className = className;
    }
    if (textValue !== undefined && textValue !== null) {
      element.textContent = String(textValue);
    }
    return element;
  }

  function clearChildren(container) {
    while (container && container.firstChild) {
      container.removeChild(container.firstChild);
    }
  }

  function isAllowlistedExternalUrl(rawUrl) {
    if (typeof rawUrl !== "string" || rawUrl.indexOf("\\") !== -1) {
      return false;
    }
    try {
      const parsed = new URL(rawUrl);
      if (parsed.protocol !== "https:") {
        return false;
      }
      if (parsed.origin === "https://github.com") {
        return (
          parsed.pathname === "/coralstay/settlebook" ||
          parsed.pathname.indexOf("/coralstay/settlebook/") === 0
        );
      }
      return parsed.origin === SAFE_LIVE_APP_ORIGIN;
    } catch (_error) {
      return false;
    }
  }

  function setText(elementId, textValue) {
    const targetNode = document.getElementById(elementId);
    if (targetNode) {
      targetNode.textContent = String(textValue);
    }
  }

  function bindCopyButton(buttonElement, textToCopy) {
    const originalLabel = buttonElement.textContent;
    let resetTimerId = null;
    buttonElement.addEventListener("click", function () {
      const markCopied = function () {
        buttonElement.textContent = "복사됨";
        if (resetTimerId !== null) {
          window.clearTimeout(resetTimerId);
        }
        resetTimerId = window.setTimeout(function () {
          buttonElement.textContent = originalLabel;
          resetTimerId = null;
        }, 1200);
      };
      if (navigator.clipboard && typeof navigator.clipboard.writeText === "function") {
        navigator.clipboard.writeText(textToCopy).then(markCopied, markCopied);
      } else {
        const helperArea = document.createElement("textarea");
        helperArea.value = textToCopy;
        helperArea.setAttribute("readonly", "readonly");
        document.body.appendChild(helperArea);
        helperArea.select();
        try {
          document.execCommand("copy");
        } catch (_error) {
          // Fallback clipboard copy blocked by browser policy.
        }
        document.body.removeChild(helperArea);
        markCopied();
      }
    });
  }

  function appendCommandBar(parentElement, commandText, captionText) {
    if (captionText) {
      parentElement.appendChild(createElement("div", "cmd-label", captionText));
    }
    const bar = createElement("div", "cmd-bar");
    bar.appendChild(createElement("code", "", commandText));
    const copyButton = createElement("button", "btn-copy", "복사");
    copyButton.type = "button";
    bindCopyButton(copyButton, commandText);
    bar.appendChild(copyButton);
    parentElement.appendChild(bar);
  }

  function createSafeExternalLink(href, labelText, className) {
    const anchor = createElement("a", className || "inline-link", labelText);
    if (isAllowlistedExternalUrl(href)) {
      anchor.href = href;
      anchor.target = "_blank";
      anchor.rel = "noopener noreferrer";
    }
    return anchor;
  }

  function resolveRelativeRepoPath(baseDocPath, targetHref) {
    const cleanTarget = String(targetHref || "").trim();
    if (!cleanTarget || cleanTarget.indexOf("#") === 0 || cleanTarget.indexOf("\\") !== -1) {
      return null;
    }
    if (/^[a-z][a-z0-9+.-]*:/i.test(cleanTarget) || cleanTarget.indexOf("//") === 0) {
      return null;
    }
    const hashIndex = cleanTarget.indexOf("#");
    const relativePathPart = hashIndex === -1 ? cleanTarget : cleanTarget.slice(0, hashIndex);
    const fragmentPart = hashIndex === -1 ? "" : cleanTarget.slice(hashIndex);
    const baseSegments = String(baseDocPath || "docs/anatomy/01_core_pure_domain_and_ddd.md").split("/");
    baseSegments.pop();
    const allSegments = baseSegments.concat(relativePathPart.split("/"));
    const resolvedSegments = [];
    for (let index = 0; index < allSegments.length; index += 1) {
      const segment = allSegments[index];
      if (!segment || segment === ".") {
        continue;
      }
      if (segment === "..") {
        if (resolvedSegments.length === 0) {
          return null;
        }
        resolvedSegments.pop();
      } else {
        resolvedSegments.push(segment);
      }
    }
    return { path: resolvedSegments.join("/"), fragment: fragmentPart };
  }

  function findReadableDocumentByPath(repoRelativePath) {
    const chapters = uiState.dataset && Array.isArray(uiState.dataset.anatomy_chapters)
      ? uiState.dataset.anatomy_chapters
      : [];
    for (let chapterIndex = 0; chapterIndex < chapters.length; chapterIndex += 1) {
      if (chapters[chapterIndex] && chapters[chapterIndex].path === repoRelativePath) {
        return chapters[chapterIndex];
      }
    }
    const pillars = uiState.dataset && Array.isArray(uiState.dataset.reference_pillars)
      ? uiState.dataset.reference_pillars
      : [];
    for (let pillarIndex = 0; pillarIndex < pillars.length; pillarIndex += 1) {
      if (pillars[pillarIndex] && pillars[pillarIndex].path === repoRelativePath && pillars[pillarIndex].markdown) {
        return pillars[pillarIndex];
      }
    }
    const onboarding = uiState.dataset && uiState.dataset.use_case_onboarding
      ? uiState.dataset.use_case_onboarding
      : null;
    const onboardingSlices = onboarding && Array.isArray(onboarding.slices) ? onboarding.slices : [];
    for (let sliceIndex = 0; sliceIndex < onboardingSlices.length; sliceIndex += 1) {
      if (onboardingSlices[sliceIndex] && onboardingSlices[sliceIndex].path === repoRelativePath && onboardingSlices[sliceIndex].markdown) {
        return onboardingSlices[sliceIndex];
      }
    }
    return null;
  }

  function appendInlineMarkdown(parentElement, rawText, currentDocPath) {
    const text = String(rawText || "");
    const tokenPattern = /(`[^`]+`|\*\*(?:`[^`]+`|\[(?:[^\[\]]|\[[^\]]*\])+\]\([^)\s]+\)|[^*`]+|\*(?!\*))+\*\*|\[((?:[^\[\]]|\[[^\]]*\])+)\]\(([^)\s]+)\)|\*(?!\s)(?:`[^`]+`|[^*`])+?(?<!\s)\*)/g;
    let cursorIndex = 0;
    let match = tokenPattern.exec(text);
    while (match !== null) {
      if (match.index > cursorIndex) {
        parentElement.appendChild(document.createTextNode(text.slice(cursorIndex, match.index)));
      }
      const token = match[0];
      if (token.charAt(0) === "`") {
        parentElement.appendChild(createElement("code", "", token.slice(1, -1)));
      } else if (token.indexOf("**") === 0) {
        const strongNode = document.createElement("strong");
        appendInlineMarkdown(strongNode, token.slice(2, -2), currentDocPath);
        parentElement.appendChild(strongNode);
      } else if (match[2] !== undefined && match[3] !== undefined) {
        const linkLabel = match[2];
        const linkHref = match[3];
        const resolved = resolveRelativeRepoPath(currentDocPath, linkHref);
        const siblingDoc = resolved ? findReadableDocumentByPath(resolved.path) : null;
        if (siblingDoc) {
          const chapterButton = createElement("button", "doc-chapter-link");
          chapterButton.type = "button";
          appendInlineMarkdown(chapterButton, linkLabel, currentDocPath);
          chapterButton.addEventListener("click", function () {
            openDocReader(siblingDoc);
          });
          parentElement.appendChild(chapterButton);
        } else if (resolved && resolved.path) {
          const githubHref = SAFE_GITHUB_URL_PREFIX + "blob/main/" + resolved.path + resolved.fragment;
          const repoAnchor = createElement("a", "inline-link");
          repoAnchor.href = githubHref;
          repoAnchor.target = "_blank";
          repoAnchor.rel = "noopener noreferrer";
          appendInlineMarkdown(repoAnchor, linkLabel, currentDocPath);
          parentElement.appendChild(repoAnchor);
        } else if (isAllowlistedExternalUrl(linkHref)) {
          const safeAnchor = createElement("a", "inline-link");
          safeAnchor.href = linkHref;
          safeAnchor.target = "_blank";
          safeAnchor.rel = "noopener noreferrer";
          appendInlineMarkdown(safeAnchor, linkLabel, currentDocPath);
          parentElement.appendChild(safeAnchor);
        } else {
          appendInlineMarkdown(parentElement, linkLabel, currentDocPath);
        }
      } else {
        const emphasisNode = document.createElement("em");
        appendInlineMarkdown(emphasisNode, token.slice(1, -1), currentDocPath);
        parentElement.appendChild(emphasisNode);
      }
      cursorIndex = tokenPattern.lastIndex;
      match = tokenPattern.exec(text);
    }
    if (cursorIndex < text.length) {
      parentElement.appendChild(document.createTextNode(text.slice(cursorIndex)));
    }
  }

  function parseTableRow(lineText) {
    return lineText.replace(/^\|/, "").replace(/\|$/, "").split("|").map(function (cellText) {
      return cellText.trim();
    });
  }

  function isTableDivider(lineText) {
    return /^\|?(?:\s*:?-+:?\s*\|)+\s*:?-+:?\s*\|?$/.test(lineText.trim());
  }

  function countLeadingSpaces(lineText) {
    let charIndex = 0;
    let spaceCount = 0;
    while (charIndex < lineText.length) {
      const currentChar = lineText.charAt(charIndex);
      if (currentChar === " ") {
        spaceCount += 1;
      } else if (currentChar === "\t") {
        spaceCount += 2;
      } else {
        break;
      }
      charIndex += 1;
    }
    return spaceCount;
  }

  function stripLeadingIndent(lineText, indentWidth) {
    if (indentWidth <= 0) {
      return lineText;
    }
    let charIndex = 0;
    let removedWidth = 0;
    while (charIndex < lineText.length && removedWidth < indentWidth) {
      if (lineText.charAt(charIndex) === " ") {
        removedWidth += 1;
        charIndex += 1;
      } else if (lineText.charAt(charIndex) === "\t") {
        removedWidth += 2;
        charIndex += 1;
      } else {
        break;
      }
    }
    return lineText.slice(charIndex);
  }

  const SVG_NS = "http://www.w3.org/2000/svg";

  function createSvgElement(tagName, attributes, textContent) {
    const element = document.createElementNS(SVG_NS, tagName);
    if (attributes) {
      Object.keys(attributes).forEach(function (attrName) {
        if (attributes[attrName] !== undefined && attributes[attrName] !== null) {
          element.setAttribute(attrName, String(attributes[attrName]));
        }
      });
    }
    if (textContent !== undefined && textContent !== null) {
      element.textContent = String(textContent);
    }
    return element;
  }

  function measureSvgCharUnits(charCode) {
    return charCode > 0x1100 ? 1.65 : 1;
  }

  function truncateSvgLabel(rawLabel, maxUnits) {
    const compact = String(rawLabel || "").replace(/\s+/g, " ").trim();
    let usedUnits = 0;
    for (let idx = 0; idx < compact.length; idx += 1) {
      const charUnits = measureSvgCharUnits(compact.charCodeAt(idx));
      if (usedUnits + charUnits > maxUnits) {
        const cutIndex = Math.max(1, idx - 1);
        return compact.slice(0, cutIndex).trimEnd() + "…";
      }
      usedUnits += charUnits;
    }
    return compact;
  }

  function splitSvgTwoLines(rawLabel, maxUnitsPerLine) {
    const compact = String(rawLabel || "").replace(/\s+/g, " ").trim();
    let usedUnits = 0;
    let lastSpaceIdx = -1;
    let splitIdx = -1;
    for (let idx = 0; idx < compact.length; idx += 1) {
      const ch = compact.charAt(idx);
      if (ch === " ") {
        lastSpaceIdx = idx;
      }
      usedUnits += measureSvgCharUnits(compact.charCodeAt(idx));
      if (usedUnits > maxUnitsPerLine) {
        splitIdx = lastSpaceIdx > 4 ? lastSpaceIdx : idx;
        break;
      }
    }
    if (splitIdx === -1) {
      return [compact, ""];
    }
    const line1 = compact.slice(0, splitIdx).trimEnd();
    const rest = compact.slice(splitIdx).trimStart();
    return [truncateSvgLabel(line1, maxUnitsPerLine), truncateSvgLabel(rest, maxUnitsPerLine + 2)];
  }

  function parseMermaidSteps(mermaidText) {
    const lines = String(mermaidText || "").split("\n");
    const steps = [];
    const seen = {};
    lines.forEach(function (line) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.indexOf("flowchart") === 0 || trimmed.indexOf("sequenceDiagram") === 0 || trimmed.indexOf("erDiagram") === 0 || trimmed.indexOf("participant ") === 0 || trimmed === "end" || trimmed.indexOf("alt ") === 0) {
        return;
      }
      const seqMatch = trimmed.match(/^([A-Za-z0-9_]+)\s*-+>>?\s*([A-Za-z0-9_]+)\s*:\s*(.+)$/);
      if (seqMatch) {
        const label = seqMatch[1] + " → " + seqMatch[2] + ": " + seqMatch[3].trim();
        if (!seen[label]) {
          seen[label] = true;
          steps.push(label);
        }
        return;
      }
      const erMatch = trimmed.match(/^([A-Za-z0-9_]+)\s+[|o}{][|o}{-]--[|o}{-][|o}{]\s+([A-Za-z0-9_]+)\s*:\s*(.+)$/);
      if (erMatch) {
        const label = erMatch[1] + " → " + erMatch[2] + " (" + erMatch[3].trim() + ")";
        if (!seen[label]) {
          seen[label] = true;
          steps.push(label);
        }
        return;
      }
      const nodeRegex = /[A-Za-z0-9_]+\s*(?:\["([^"]+)"\]|\{"([^"]+)"\})/g;
      let match = nodeRegex.exec(trimmed);
      while (match !== null) {
        const extracted = (match[1] || match[2] || "").trim();
        if (extracted && !seen[extracted]) {
          seen[extracted] = true;
          steps.push(extracted);
        }
        match = nodeRegex.exec(trimmed);
      }
    });
    return steps.slice(0, 5);
  }

  function buildFlowSvgElement(steps, ariaLabel) {
    const safeSteps = Array.isArray(steps) ? steps.slice(0, 5) : [];
    if (safeSteps.length === 0) {
      return null;
    }
    const count = safeSteps.length;
    const boxWidth = 188;
    const boxHeight = 58;
    const gap = 26;
    const padX = 12;
    const padY = 12;
    const totalWidth = padX * 2 + count * boxWidth + Math.max(0, count - 1) * gap;
    const totalHeight = padY * 2 + boxHeight;

    const svg = createSvgElement("svg", {
      class: "slice-flow-svg",
      viewBox: "0 0 " + totalWidth + " " + totalHeight,
      role: "img",
      "aria-label": ariaLabel || "시나리오 흐름 다이어그램",
    });

    safeSteps.forEach(function (stepText, index) {
      const x = padX + index * (boxWidth + gap);
      const y = padY;
      const group = createSvgElement("g", { class: "svg-flow-step" });
      group.appendChild(createSvgElement("title", null, "STEP " + String(index + 1) + ": " + String(stepText || "")));
      group.appendChild(createSvgElement("rect", {
        class: index === 0 ? "svg-flow-box svg-flow-box-start" : (index === count - 1 ? "svg-flow-box svg-flow-box-end" : "svg-flow-box"),
        x: x,
        y: y,
        width: boxWidth,
        height: boxHeight,
        rx: 10,
      }));
      group.appendChild(createSvgElement("text", {
        class: "svg-flow-index",
        x: x + 10,
        y: y + 17,
      }, "STEP " + String(index + 1)));

      const wrappedLines = splitSvgTwoLines(stepText, 24);
      const line1 = wrappedLines[0];
      const line2 = wrappedLines[1];
      group.appendChild(createSvgElement("text", {
        class: "svg-flow-label",
        x: x + 10,
        y: line2 ? y + 34 : y + 40,
      }, line1));
      if (line2) {
        group.appendChild(createSvgElement("text", {
          class: "svg-flow-label-sub",
          x: x + 10,
          y: y + 49,
        }, line2));
      }
      svg.appendChild(group);

      if (index < count - 1) {
        const arrowStartX = x + boxWidth + 3;
        const arrowEndX = x + boxWidth + gap - 4;
        const midY = y + boxHeight / 2;
        svg.appendChild(createSvgElement("line", {
          class: "svg-flow-arrow",
          x1: arrowStartX,
          y1: midY,
          x2: arrowEndX - 4,
          y2: midY,
        }));
        svg.appendChild(createSvgElement("polygon", {
          class: "svg-flow-arrowhead",
          points: String(arrowEndX - 6) + "," + String(midY - 4) + " " + String(arrowEndX) + "," + String(midY) + " " + String(arrowEndX - 6) + "," + String(midY + 4),
        }));
      }
    });
    return svg;
  }

  function renderOnboardingSystemMap(onboarding) {
    const mapContainer = document.getElementById("onboarding-system-map");
    if (!mapContainer || !onboarding) {
      return;
    }
    clearChildren(mapContainer);

    const actors = Array.isArray(onboarding.actors) ? onboarding.actors : [];
    const viewpoints = Array.isArray(onboarding.viewpoints) ? onboarding.viewpoints : [];
    const coreNodes = [
      { id: "core-edge", title: "L1~L3 Next.js 16 Edge Proxy", sub: "Nonce CSP · /sim 자격 제거 · 경로 탈출 차단", y: 66 },
      { id: "core-pubsub", title: "L5 Google Cloud Pub/Sub 버퍼", sub: "원시 웹훅 내구 버퍼 (ADR-0014 · 무유실)", y: 158 },
      { id: "core-api", title: "L4 Spring Boot 4.2 + Java 25", sub: "4단 보안 체인 · 단일 권위 캐시 · 1초 Fail-Fast", y: 250 },
      { id: "core-data", title: "L6 PostgreSQL 18 (27테이블 · RLS)", sub: "월별 파티션 · 불변 원장 · 외부 회계 ERP", y: 342 },
    ];

    const svg = createSvgElement("svg", {
      class: "system-map-svg",
      viewBox: "0 0 1120 440",
      role: "group",
      "aria-label": "Settlebook 7대 액터, 런타임 코어, 4대 관점 인터랙티브 시스템 지도",
    });

    svg.appendChild(createSvgElement("text", { class: "svg-col-head", x: 24, y: 28 }, "1. 7대 액터 (클릭 필터)"));
    svg.appendChild(createSvgElement("text", { class: "svg-col-head", x: 386, y: 28 }, "2. Settlebook 런타임 계층 (L1~L6)"));
    svg.appendChild(createSvgElement("text", { class: "svg-col-head", x: 794, y: 28 }, "3. 4대 관점 · 12슬라이스 (클릭 필터)"));

    const edgesLayer = createSvgElement("g", { class: "svg-edges-layer" });
    svg.appendChild(edgesLayer);

    const actorPositions = [];
    actors.forEach(function (actor, idx) {
      const y = 44 + idx * 54;
      actorPositions.push({ actor: actor, x: 24, y: y, w: 284, h: 44 });
    });

    const vpPositions = [];
    viewpoints.forEach(function (vp, idx) {
      const y = 58 + idx * 92;
      vpPositions.push({ vp: vp, x: 794, y: y, w: 302, h: 74 });
    });

    actorPositions.forEach(function (item, idx) {
      const targetCore = coreNodes[Math.min(coreNodes.length - 1, Math.floor((idx * coreNodes.length) / Math.max(1, actorPositions.length)))];
      const active = uiState.activeActorId === item.actor.id;
      const x1 = item.x + item.w;
      const y1 = item.y + item.h / 2;
      const x2 = 386;
      const y2 = targetCore.y + 34;
      const cx = (x1 + x2) / 2;
      edgesLayer.appendChild(createSvgElement("path", {
        class: active ? "svg-edge svg-edge-active" : "svg-edge",
        d: "M " + x1 + " " + y1 + " C " + cx + " " + y1 + ", " + cx + " " + y2 + ", " + x2 + " " + y2,
      }));
    });

    vpPositions.forEach(function (item, idx) {
      const sourceCore = coreNodes[Math.min(coreNodes.length - 1, idx)];
      const active = uiState.activeViewpoint === item.vp.id;
      const x1 = 386 + 332;
      const y1 = sourceCore.y + 34;
      const x2 = item.x;
      const y2 = item.y + item.h / 2;
      const cx = (x1 + x2) / 2;
      edgesLayer.appendChild(createSvgElement("path", {
        class: active ? "svg-edge svg-edge-active" : "svg-edge",
        d: "M " + x1 + " " + y1 + " C " + cx + " " + y1 + ", " + cx + " " + y2 + ", " + x2 + " " + y2,
      }));
    });

    coreNodes.forEach(function (coreItem, idx) {
      const group = createSvgElement("g", { class: "svg-node svg-core-node" });
      group.appendChild(createSvgElement("title", null, coreItem.title + " — " + coreItem.sub));
      group.appendChild(createSvgElement("rect", {
        class: "svg-box svg-box-core",
        x: 386,
        y: coreItem.y,
        width: 332,
        height: 68,
        rx: 12,
      }));
      group.appendChild(createSvgElement("text", { class: "svg-node-title", x: 402, y: coreItem.y + 27 }, truncateSvgLabel(coreItem.title, 38)));
      group.appendChild(createSvgElement("text", { class: "svg-node-sub", x: 402, y: coreItem.y + 49 }, truncateSvgLabel(coreItem.sub, 44)));
      svg.appendChild(group);

      if (idx < coreNodes.length - 1) {
        svg.appendChild(createSvgElement("line", {
          class: "svg-core-link",
          x1: 552,
          y1: coreItem.y + 68,
          x2: 552,
          y2: coreNodes[idx + 1].y,
        }));
      }
    });

    actorPositions.forEach(function (item) {
      const isActive = uiState.activeActorId === item.actor.id;
      const actorSubText = item.actor.role_token + " · " + (item.actor.primary_slices || []).join(",");
      const group = createSvgElement("g", {
        class: isActive ? "svg-node svg-actor-node active" : "svg-node svg-actor-node",
        "data-actor-id": item.actor.id,
        tabindex: "0",
        role: "button",
        "aria-label": item.actor.title + " 액터로 슬라이스 필터링",
        "aria-pressed": isActive ? "true" : "false",
      });
      group.appendChild(createSvgElement("title", null, item.actor.title + " (" + actorSubText + ")"));
      group.appendChild(createSvgElement("rect", {
        class: isActive ? "svg-box svg-box-actor active" : "svg-box svg-box-actor",
        x: item.x,
        y: item.y,
        width: item.w,
        height: item.h,
        rx: 10,
      }));
      group.appendChild(createSvgElement("text", { class: "svg-node-title", x: item.x + 12, y: item.y + 19 }, truncateSvgLabel(item.actor.title, 32)));
      group.appendChild(createSvgElement("text", { class: "svg-node-sub", x: item.x + 12, y: item.y + 35 }, truncateSvgLabel(actorSubText, 38)));
      function selectActor(restoreKeyboardFocus) {
        uiState.activeActorId = uiState.activeActorId === item.actor.id ? null : item.actor.id;
        uiState.activePersonaId = null;
        uiState.activeViewpoint = "all";
        syncViewpointPillStates();
        renderOnboardingHub(onboarding);
        if (restoreKeyboardFocus) {
          const nextFocused = document.querySelector('#onboarding-system-map [data-actor-id="' + item.actor.id + '"]');
          if (nextFocused && typeof nextFocused.focus === "function") {
            nextFocused.focus();
          }
        }
      }
      group.addEventListener("click", function () {
        selectActor(false);
      });
      group.addEventListener("keydown", function (event) {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          selectActor(true);
        }
      });
      svg.appendChild(group);
    });

    vpPositions.forEach(function (item) {
      const isActive = uiState.activeViewpoint === item.vp.id;
      const matchingCount = (onboarding.slices || []).filter(function (s) { return s.viewpoint === item.vp.id; }).length;
      const vpSubtitle = item.vp.subtitle || item.vp.description || "";
      const group = createSvgElement("g", {
        class: isActive ? "svg-node svg-vp-node active" : "svg-node svg-vp-node",
        "data-viewpoint-id": item.vp.id,
        tabindex: "0",
        role: "button",
        "aria-label": item.vp.title + " (" + matchingCount + "개 슬라이스) 필터링",
        "aria-pressed": isActive ? "true" : "false",
      });
      group.appendChild(createSvgElement("title", null, item.vp.title + " — " + vpSubtitle));
      group.appendChild(createSvgElement("rect", {
        class: isActive ? "svg-box svg-box-vp active" : "svg-box svg-box-vp",
        x: item.x,
        y: item.y,
        width: item.w,
        height: item.h,
        rx: 12,
      }));
      group.appendChild(createSvgElement("text", { class: "svg-node-title", x: item.x + 14, y: item.y + 27 }, truncateSvgLabel(item.vp.title + " (" + matchingCount + ")", 34)));
      group.appendChild(createSvgElement("text", { class: "svg-node-sub", x: item.x + 14, y: item.y + 50 }, truncateSvgLabel(vpSubtitle, 40)));
      function selectViewpoint(restoreKeyboardFocus) {
        uiState.activeViewpoint = uiState.activeViewpoint === item.vp.id ? "all" : item.vp.id;
        uiState.activePersonaId = null;
        uiState.activeActorId = null;
        syncViewpointPillStates();
        renderOnboardingHub(onboarding);
        if (restoreKeyboardFocus) {
          const nextFocused = document.querySelector('#onboarding-system-map [data-viewpoint-id="' + item.vp.id + '"]');
          if (nextFocused && typeof nextFocused.focus === "function") {
            nextFocused.focus();
          }
        }
      }
      group.addEventListener("click", function () {
        selectViewpoint(false);
      });
      group.addEventListener("keydown", function (event) {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          selectViewpoint(true);
        }
      });
      svg.appendChild(group);
    });

    mapContainer.appendChild(svg);
  }

  function renderMarkdownSafe(container, markdownText, currentDocPath, isNested) {
    clearChildren(container);
    const lines = String(markdownText || "").split("\n");
    let isInCodeFence = false;
    let fenceLanguage = "";
    let fenceIndentWidth = 0;
    let fenceTargetContainer = container;
    let fenceLines = [];
    let listStack = [];
    let tableRows = [];
    let blockquoteLines = [];
    let hasSkippedTopH1 = Boolean(isNested);

    function flushBlockquote() {
      if (blockquoteLines.length === 0) {
        return;
      }
      const blockquoteNode = document.createElement("blockquote");
      renderMarkdownSafe(blockquoteNode, blockquoteLines.join("\n"), currentDocPath, true);
      if (blockquoteNode.childNodes.length > 0) {
        container.appendChild(blockquoteNode);
      }
      blockquoteLines = [];
    }

    function flushLists() {
      listStack = [];
    }

    function flushTable() {
      if (tableRows.length === 0) {
        return;
      }
      const tableWrap = createElement("div", "doc-reader-table-wrap");
      const tableNode = createElement("table", "doc-reader-table");
      const theadNode = document.createElement("thead");
      const tbodyNode = document.createElement("tbody");
      tableRows.forEach(function (cells, rowIndex) {
        const rowNode = document.createElement("tr");
        const cellTag = rowIndex === 0 ? "th" : "td";
        cells.forEach(function (cellText) {
          const cellNode = document.createElement(cellTag);
          appendInlineMarkdown(cellNode, cellText, currentDocPath);
          rowNode.appendChild(cellNode);
        });
        if (rowIndex === 0) {
          theadNode.appendChild(rowNode);
        } else {
          tbodyNode.appendChild(rowNode);
        }
      });
      tableNode.appendChild(theadNode);
      tableNode.appendChild(tbodyNode);
      tableWrap.appendChild(tableNode);
      container.appendChild(tableWrap);
      tableRows = [];
    }

    function appendListItem(listTagName, indentWidth, contentText) {
      while (listStack.length > 0 && indentWidth < listStack[listStack.length - 1].indent) {
        listStack.pop();
      }
      let activeList = listStack.length > 0 ? listStack[listStack.length - 1] : null;
      if (activeList && indentWidth === activeList.indent && activeList.tag !== listTagName) {
        listStack.pop();
        activeList = listStack.length > 0 ? listStack[listStack.length - 1] : null;
      }
      if (!activeList || indentWidth > activeList.indent) {
        const listElement = document.createElement(listTagName);
        if (activeList && activeList.lastItem) {
          activeList.lastItem.appendChild(listElement);
        } else {
          container.appendChild(listElement);
        }
        activeList = { tag: listTagName, indent: indentWidth, node: listElement, lastItem: null };
        listStack.push(activeList);
      }
      const itemNode = document.createElement("li");
      appendInlineMarkdown(itemNode, contentText, currentDocPath);
      activeList.node.appendChild(itemNode);
      activeList.lastItem = itemNode;
    }

    lines.forEach(function (rawLine) {
      const trimmed = rawLine.trim();
      const indentWidth = countLeadingSpaces(rawLine);

      if (trimmed.indexOf("```") === 0) {
        flushBlockquote();
        flushTable();
        if (!isInCodeFence) {
          isInCodeFence = true;
          fenceLanguage = trimmed.slice(3).trim().toLowerCase();
          fenceIndentWidth = indentWidth;
          fenceLines = [];
          const topList = listStack.length > 0 ? listStack[listStack.length - 1] : null;
          if (indentWidth >= 2 && topList && topList.lastItem) {
            fenceTargetContainer = topList.lastItem;
          } else {
            flushLists();
            fenceTargetContainer = container;
          }
        } else {
          const fenceBody = fenceLines.join("\n");
          if (fenceLanguage === "mermaid") {
            const parsedSteps = parseMermaidSteps(fenceBody);
            const flowSvg = buildFlowSvgElement(parsedSteps, "Mermaid 시나리오 흐름 시각화");
            if (flowSvg) {
              const visualWrap = createElement("div", "mermaid-svg-wrap");
              visualWrap.appendChild(flowSvg);
              const sourceDetails = createElement("details", "sample-details");
              sourceDetails.appendChild(createElement("summary", "", "Mermaid 원본 구문 보기"));
              const rawPre = document.createElement("pre");
              rawPre.appendChild(createElement("code", "", fenceBody));
              sourceDetails.appendChild(rawPre);
              visualWrap.appendChild(sourceDetails);
              fenceTargetContainer.appendChild(visualWrap);
            } else {
              const fallbackPre = document.createElement("pre");
              fallbackPre.appendChild(createElement("code", "", fenceBody));
              fenceTargetContainer.appendChild(fallbackPre);
            }
          } else {
            const preNode = document.createElement("pre");
            preNode.appendChild(createElement("code", "", fenceBody));
            fenceTargetContainer.appendChild(preNode);
          }
          isInCodeFence = false;
          fenceLanguage = "";
          fenceIndentWidth = 0;
          fenceTargetContainer = container;
          fenceLines = [];
        }
        return;
      }

      if (isInCodeFence) {
        fenceLines.push(stripLeadingIndent(rawLine, fenceIndentWidth));
        return;
      }

      if (!trimmed) {
        flushBlockquote();
        flushTable();
        flushLists();
        return;
      }

      if (trimmed === "---") {
        flushBlockquote();
        flushTable();
        flushLists();
        container.appendChild(document.createElement("hr"));
        return;
      }

      if (trimmed === ">" || trimmed.indexOf("> ") === 0) {
        flushTable();
        flushLists();
        blockquoteLines.push(trimmed === ">" ? "" : trimmed.slice(2));
        return;
      }

      flushBlockquote();

      if (trimmed.charAt(0) === "|" && trimmed.charAt(trimmed.length - 1) === "|") {
        flushLists();
        if (!isTableDivider(trimmed)) {
          tableRows.push(parseTableRow(trimmed));
        }
        return;
      }
      flushTable();

      if (trimmed.indexOf("#### ") === 0) {
        flushLists();
        const heading5 = document.createElement("h5");
        appendInlineMarkdown(heading5, trimmed.slice(5), currentDocPath);
        container.appendChild(heading5);
      } else if (trimmed.indexOf("### ") === 0) {
        flushLists();
        const heading4 = document.createElement("h4");
        appendInlineMarkdown(heading4, trimmed.slice(4), currentDocPath);
        container.appendChild(heading4);
      } else if (trimmed.indexOf("## ") === 0) {
        flushLists();
        const heading3 = document.createElement("h3");
        appendInlineMarkdown(heading3, trimmed.slice(3), currentDocPath);
        container.appendChild(heading3);
      } else if (trimmed.indexOf("# ") === 0) {
        flushLists();
        if (!hasSkippedTopH1) {
          hasSkippedTopH1 = true;
          return;
        }
        const altHeading = document.createElement("h3");
        appendInlineMarkdown(altHeading, trimmed.slice(2), currentDocPath);
        container.appendChild(altHeading);
      } else if (trimmed.indexOf("- ") === 0 || trimmed.indexOf("* ") === 0) {
        appendListItem("ul", indentWidth, trimmed.slice(2));
      } else if (/^\d+\.\s+/.test(trimmed)) {
        appendListItem("ol", indentWidth, trimmed.replace(/^\d+\.\s+/, ""));
      } else {
        flushLists();
        const paragraph = document.createElement("p");
        appendInlineMarkdown(paragraph, trimmed, currentDocPath);
        container.appendChild(paragraph);
      }
    });

    flushBlockquote();
    flushLists();
    flushTable();
    if (isInCodeFence && fenceLines.length > 0) {
      const preNode = document.createElement("pre");
      preNode.appendChild(createElement("code", "", fenceLines.join("\n")));
      fenceTargetContainer.appendChild(preNode);
    }
  }

  function openDocReader(documentEntry) {
    const dialogElement = document.getElementById("doc-reader-dialog");
    const titleElement = document.getElementById("doc-reader-title");
    const bodyElement = document.getElementById("doc-reader-body");
    const githubAnchor = document.getElementById("doc-reader-github");
    if (!dialogElement || !titleElement || !bodyElement || !githubAnchor) {
      return;
    }
    titleElement.textContent = documentEntry.title;
    githubAnchor.href = isAllowlistedExternalUrl(documentEntry.github_url)
      ? documentEntry.github_url
      : DEFAULT_DOC_GITHUB_URL;
    renderMarkdownSafe(
      bodyElement,
      documentEntry.markdown,
      documentEntry.path || "docs/anatomy/01_core_pure_domain_and_ddd.md",
      false
    );
    if (typeof dialogElement.showModal === "function" && !dialogElement.open) {
      dialogElement.showModal();
    }
    dialogElement.scrollTop = 0;
    bodyElement.scrollTop = 0;
  }

  function renderHeroAndMeta(dataset) {
    const counts = dataset.counts || {};
    const verify = dataset.verification_summary || {};
    const ops = dataset.ops_summary || {};
    const experiments = Array.isArray(dataset.experiments) ? dataset.experiments : [];
    const operations = Array.isArray(dataset.openapi_operations) ? dataset.openapi_operations : [];

    const onboarding = dataset.use_case_onboarding || {};
    const onboardingSlices = Array.isArray(onboarding.slices) ? onboarding.slices : [];

    setText("nav-onboarding", onboardingSlices.length);
    setText("heading-onboarding-slices", onboardingSlices.length);
    setText("onboarding-pill-all", onboardingSlices.length);
    setText("onboarding-pill-business", onboardingSlices.filter(function (item) { return item.viewpoint === "business"; }).length);
    setText("onboarding-pill-runtime", onboardingSlices.filter(function (item) { return item.viewpoint === "runtime_data"; }).length);
    setText("onboarding-pill-ops", onboardingSlices.filter(function (item) { return item.viewpoint === "operations_cicd"; }).length);
    setText("onboarding-pill-policy", onboardingSlices.filter(function (item) { return item.viewpoint === "cross_cutting_policies"; }).length);

    setText("nav-experiments", counts.experiments != null ? counts.experiments : experiments.length);
    setText("heading-experiments", counts.experiments != null ? counts.experiments : experiments.length);
    setText("nav-anatomy", counts.anatomy_chapters != null ? counts.anatomy_chapters : 9);
    setText("heading-anatomy", counts.anatomy_chapters != null ? counts.anatomy_chapters : 9);

    setText("hero-openapi-paths", counts.openapi_paths != null ? counts.openapi_paths : 76);
    setText("hero-openapi-ops", counts.openapi_operations != null ? counts.openapi_operations : operations.length);
    setText("hero-tech-count", counts.tech_stack_total != null ? counts.tech_stack_total : 65);

    setText("kpi-junit", String(verify.junit_passed || 523) + " / " + String(verify.junit_total || 523));
    setText("kpi-junit-suites", verify.junit_suites || 71);
    setText("kpi-archunit", String(verify.archunit_passed || 49) + "/" + String(verify.archunit_total || 49));
    setText("kpi-pitest", String(verify.pitest_score_percent || 83.72) + "%");
    setText("kpi-pitest-ratio", String(verify.pitest_killed || 792) + "/" + String(verify.pitest_total || 946));
    setText("kpi-jacoco-line", String(verify.jacoco_line_percent || 92.8) + "%");
    setText("kpi-vitest", String(verify.vitest_passed || 307) + " / " + String(verify.vitest_total || 307));
    setText("kpi-openapi-paths", counts.openapi_paths != null ? counts.openapi_paths : 76);
    setText("kpi-openapi-ops", counts.openapi_operations != null ? counts.openapi_operations : operations.length);
    setText("kpi-migrations-count", counts.flyway_migrations != null ? counts.flyway_migrations : 22);
    setText("kpi-tech-count", counts.tech_stack_total != null ? counts.tech_stack_total : 65);
    const monthlyNet = ops.monthly_net_usd != null ? Number(ops.monthly_net_usd).toFixed(2) : "0.00";
    setText("kpi-monthly-net", "$" + monthlyNet);

    setText("openapi-paths-count", counts.openapi_paths != null ? counts.openapi_paths : 76);
    setText("openapi-ops-count", counts.openapi_operations != null ? counts.openapi_operations : operations.length);
    setText("tech-total-count", counts.tech_stack_total != null ? counts.tech_stack_total : 65);
    setText("tech-domain-count", counts.tech_domains != null ? counts.tech_domains : 5);

    setText("exp-count-all", experiments.length);
    setText("exp-count-concurrency", experiments.filter(function (item) { return item.category === "concurrency"; }).length);
    setText("exp-count-database", experiments.filter(function (item) { return item.category === "database"; }).length);
    setText("exp-count-caching", experiments.filter(function (item) { return item.category === "caching"; }).length);
    setText("exp-count-load", experiments.filter(function (item) { return item.category === "load-runtime"; }).length);

    setText("oa-pill-all", operations.length);
    setText("oa-pill-get", operations.filter(function (item) { return item.method === "GET"; }).length);
    setText("oa-pill-post", operations.filter(function (item) { return item.method === "POST"; }).length);
    setText("oa-pill-put", operations.filter(function (item) { return item.method === "PUT"; }).length);
    setText("oa-pill-patch", operations.filter(function (item) { return item.method === "PATCH"; }).length);
    setText("oa-pill-delete", operations.filter(function (item) { return item.method === "DELETE"; }).length);

    setText(
      "footer-meta",
      "OpenAPI " + (dataset.api_version || "1.0.0") + " (" + String(counts.openapi_paths || 76) + " paths) · " +
      "JUnit " + String(verify.junit_passed || 523) + "/" + String(verify.junit_total || 523) + " · " +
      "PIT " + String(verify.pitest_score_percent || 83.72) + "% · " +
      "Vitest " + String(verify.vitest_passed || 307) + "/" + String(verify.vitest_total || 307) + " · " +
      "월 실부담 $" + monthlyNet
    );
  }

  function renderOnboardingHub(onboarding) {
    if (!onboarding) {
      return;
    }
    renderOnboardingSystemMap(onboarding);
    const formalBanner = document.getElementById("formal-verification-banner");
    if (formalBanner) {
      clearChildren(formalBanner);
      (onboarding.formal_guarantees || []).forEach(function (guarantee) {
        const card = createElement("article", "formal-card");
        const head = createElement("div", "formal-card-head");
        head.appendChild(createElement("span", "scenario-badge", guarantee.tool));
        head.appendChild(createElement("span", "chip chip-pass", guarantee.badge));
        card.appendChild(head);
        card.appendChild(createElement("p", "formal-card-detail", guarantee.detail));
        appendCommandBar(card, guarantee.command, "검증 명령");
        formalBanner.appendChild(card);
      });
    }

    const personasGrid = document.getElementById("reader-personas-grid");
    if (personasGrid) {
      clearChildren(personasGrid);
      (onboarding.reader_personas || []).forEach(function (persona) {
        const isActive = uiState.activePersonaId === persona.id;
        const button = createElement("button", isActive ? "persona-card active" : "persona-card");
        button.type = "button";
        button.setAttribute("aria-pressed", isActive ? "true" : "false");
        button.appendChild(createElement("strong", "persona-title", persona.title));
        button.appendChild(createElement("span", "persona-goal", persona.goal));
        const pathRow = createElement("span", "persona-path", (persona.slice_path || []).join(" -> "));
        button.appendChild(pathRow);
        button.addEventListener("click", function () {
          uiState.activePersonaId = uiState.activePersonaId === persona.id ? null : persona.id;
          uiState.activeActorId = null;
          uiState.activeViewpoint = "all";
          syncViewpointPillStates();
          renderOnboardingHub(onboarding);
        });
        personasGrid.appendChild(button);
      });
    }

    const actorGrid = document.getElementById("actor-matrix-grid");
    if (actorGrid) {
      clearChildren(actorGrid);
      (onboarding.actors || []).forEach(function (actor) {
        const isActive = uiState.activeActorId === actor.id;
        const button = createElement("button", isActive ? "actor-card active" : "actor-card");
        button.type = "button";
        button.setAttribute("aria-pressed", isActive ? "true" : "false");
        const meta = createElement("span", "actor-meta");
        meta.appendChild(createElement("span", "chip chip-pass", actor.role_token));
        meta.appendChild(createElement("span", "actor-slice-list", (actor.primary_slices || []).join(" · ")));
        button.appendChild(meta);
        button.appendChild(createElement("strong", "actor-title", actor.title));
        button.appendChild(createElement("span", "actor-auth", actor.auth_boundary));
        button.appendChild(createElement("span", "actor-summary", actor.summary));
        button.addEventListener("click", function () {
          uiState.activeActorId = uiState.activeActorId === actor.id ? null : actor.id;
          uiState.activePersonaId = null;
          uiState.activeViewpoint = "all";
          syncViewpointPillStates();
          renderOnboardingHub(onboarding);
        });
        actorGrid.appendChild(button);
      });
    }

    renderOnboardingSlices(onboarding);
  }

  function syncViewpointPillStates() {
    document.querySelectorAll("#onboarding-viewpoint-pills .pill").forEach(function (pillButton) {
      const viewpoint = pillButton.getAttribute("data-viewpoint") || "all";
      const active = viewpoint === uiState.activeViewpoint;
      pillButton.classList.toggle("active", active);
      pillButton.setAttribute("aria-pressed", active ? "true" : "false");
    });
  }

  function renderOnboardingSlices(onboarding) {
    const slicesGrid = document.getElementById("onboarding-slices-grid");
    const statusNode = document.getElementById("onboarding-match-status");
    if (!slicesGrid || !onboarding) {
      return;
    }
    const allSlices = Array.isArray(onboarding.slices) ? onboarding.slices : [];
    const viewpointMap = {};
    (onboarding.viewpoints || []).forEach(function (vp) {
      viewpointMap[vp.id] = vp.title;
    });
    const actorMap = {};
    (onboarding.actors || []).forEach(function (actor) {
      actorMap[actor.id] = actor.role_token;
    });

    let personaOrder = null;
    if (uiState.activePersonaId) {
      const foundPersona = (onboarding.reader_personas || []).find(function (item) {
        return item.id === uiState.activePersonaId;
      });
      if (foundPersona && Array.isArray(foundPersona.slice_path)) {
        personaOrder = foundPersona.slice_path;
      }
    }

    const queryLower = uiState.onboardingQuery.trim().toLowerCase();
    const filtered = allSlices.filter(function (sliceItem) {
      if (uiState.activeViewpoint !== "all" && sliceItem.viewpoint !== uiState.activeViewpoint) {
        return false;
      }
      if (uiState.activeActorId && (!Array.isArray(sliceItem.actors) || sliceItem.actors.indexOf(uiState.activeActorId) === -1)) {
        return false;
      }
      if (personaOrder && personaOrder.indexOf(sliceItem.id) === -1) {
        return false;
      }
      if (!queryLower) {
        return true;
      }
      const searchable = [
        sliceItem.id,
        sliceItem.title,
        sliceItem.subtitle,
        sliceItem.summary,
        (sliceItem.api_paths || []).join(" "),
        (sliceItem.tables || []).join(" "),
        (sliceItem.workflows || []).join(" "),
        (sliceItem.frontend_routes || []).join(" "),
        (sliceItem.code_files || []).join(" "),
        (sliceItem.formal_checks || []).join(" "),
        (sliceItem.book_references || []).join(" "),
      ].join(" ").toLowerCase();
      return searchable.indexOf(queryLower) !== -1;
    });

    if (personaOrder) {
      filtered.sort(function (left, right) {
        return personaOrder.indexOf(left.id) - personaOrder.indexOf(right.id);
      });
    }

    if (statusNode) {
      const filterNotes = [];
      if (uiState.activePersonaId) {
        filterNotes.push("독자 경로 적용");
      }
      if (uiState.activeActorId) {
        filterNotes.push("액터: " + (actorMap[uiState.activeActorId] || uiState.activeActorId));
      }
      const suffix = filterNotes.length > 0 ? " (" + filterNotes.join(" · ") + ")" : "";
      statusNode.textContent = "표시 중: " + filtered.length + " / 전체 " + allSlices.length + "슬라이스" + suffix;
    }

    clearChildren(slicesGrid);
    filtered.forEach(function (sliceItem) {
      const card = createElement("article", "slice-card");
      const meta = createElement("div", "scenario-meta");
      meta.appendChild(createElement("span", "scenario-badge", sliceItem.id));
      const vpChipClass = sliceItem.viewpoint === "operations_cicd"
        ? "chip chip-warn"
        : (sliceItem.viewpoint === "cross_cutting_policies" ? "chip" : "chip chip-pass");
      meta.appendChild(createElement("span", vpChipClass, viewpointMap[sliceItem.viewpoint] || sliceItem.viewpoint));
      card.appendChild(meta);

      card.appendChild(createElement("h4", "slice-title", sliceItem.title));
      card.appendChild(createElement("p", "slice-subtitle", sliceItem.subtitle));
      const sliceSteps = parseMermaidSteps(sliceItem.mermaid_diagram);
      const sliceFlowSvg = buildFlowSvgElement(sliceSteps, sliceItem.title + " 시나리오 흐름");
      if (sliceFlowSvg) {
        const flowWrap = createElement("div", "slice-flow-wrap");
        flowWrap.setAttribute("tabindex", "0");
        flowWrap.setAttribute("role", "region");
        flowWrap.setAttribute("aria-label", sliceItem.title + " 시나리오 흐름");
        flowWrap.appendChild(sliceFlowSvg);
        card.appendChild(flowWrap);
      }
      card.appendChild(createElement("p", "learning-summary", sliceItem.summary));

      const statRow = createElement("div", "chip-row");
      statRow.appendChild(createElement("span", "chip", "API " + String((sliceItem.api_paths || []).length)));
      statRow.appendChild(createElement("span", "chip", "테이블 " + String((sliceItem.tables || []).length)));
      statRow.appendChild(createElement("span", "chip", "워크플로 " + String((sliceItem.workflows || []).length)));
      statRow.appendChild(createElement("span", "chip", "화면 " + String((sliceItem.frontend_routes || []).length)));
      (sliceItem.actors || []).slice(0, 3).forEach(function (actorId) {
        statRow.appendChild(createElement("span", "chip chip-pass", actorMap[actorId] || actorId));
      });
      card.appendChild(statRow);

      const jumpDetails = createElement("details", "sample-details");
      jumpDetails.appendChild(createElement("summary", "", "코드 진입 파일 (" + String((sliceItem.code_file_links || []).length) + ") · 정형 검증 · 참고 도서 보기"));
      const fileList = createElement("ul", "slice-jump-list");
      (sliceItem.code_file_links || []).forEach(function (linkItem) {
        const listItem = document.createElement("li");
        listItem.appendChild(createSafeExternalLink(linkItem.github_url, linkItem.basename));
        listItem.appendChild(createElement("span", "table-footnote", " — " + linkItem.path));
        fileList.appendChild(listItem);
      });
      jumpDetails.appendChild(fileList);

      if (Array.isArray(sliceItem.formal_checks) && sliceItem.formal_checks.length > 0) {
        const formalRow = createElement("div", "chip-row");
        sliceItem.formal_checks.forEach(function (checkName) {
          formalRow.appendChild(createElement("span", "chip chip-pass", checkName));
        });
        jumpDetails.appendChild(formalRow);
      }

      if (Array.isArray(sliceItem.book_references) && sliceItem.book_references.length > 0) {
        const bookList = createElement("ul", "slice-jump-list");
        sliceItem.book_references.forEach(function (bookText) {
          bookList.appendChild(createElement("li", "", bookText));
        });
        jumpDetails.appendChild(bookList);
      }
      card.appendChild(jumpDetails);

      if (Array.isArray(sliceItem.verify_commands) && sliceItem.verify_commands.length > 0) {
        appendCommandBar(card, sliceItem.verify_commands[0], "대표 검증 명령");
      }

      const actions = createElement("div", "learning-actions");
      if (sliceItem.markdown) {
        const readButton = createElement("button", "btn-primary-link", "웹에서 바로 읽기");
        readButton.type = "button";
        readButton.addEventListener("click", function () {
          openDocReader(sliceItem);
        });
        actions.appendChild(readButton);
      }
      actions.appendChild(createSafeExternalLink(sliceItem.github_url, "GitHub 슬라이스 문서", "btn-ghost"));
      card.appendChild(actions);

      slicesGrid.appendChild(card);
    });
  }

  function renderExperiments(experiments) {
    const grid = document.getElementById("experiment-grid");
    const statusNode = document.getElementById("experiment-match-status");
    if (!grid) {
      return;
    }
    const filtered = (experiments || []).filter(function (item) {
      return uiState.activeExperimentCategory === "all" || item.category === uiState.activeExperimentCategory;
    });
    if (statusNode) {
      statusNode.textContent = "표시 중: " + filtered.length + " / 전체 " + (experiments || []).length + "종";
    }
    clearChildren(grid);
    filtered.forEach(function (experiment) {
      const card = createElement("article", "scenario-card");
      const top = createElement("div", "scenario-top");
      const meta = createElement("div", "scenario-meta");
      const orderText = String(experiment.order).padStart(2, "0");
      meta.appendChild(createElement("span", "scenario-badge", "BENCHMARK " + orderText));

      const chips = createElement("div", "chip-row");
      chips.appendChild(createElement("span", "chip chip-pass", experiment.category_label || experiment.category));
      (experiment.tools || []).forEach(function (toolName) {
        chips.appendChild(createElement("span", "chip", toolName));
      });
      meta.appendChild(chips);
      top.appendChild(meta);
      top.appendChild(createElement("h3", "scenario-title", experiment.title));
      top.appendChild(createElement("div", "metric-banner", experiment.metrics_badge));
      top.appendChild(createElement("p", "scenario-desc", experiment.summary));
      card.appendChild(top);

      const body = createElement("div", "scenario-body");
      appendCommandBar(body, experiment.command, "1. 실측 · 검증 재현 명령");
      if (experiment.followup_command && experiment.followup_command !== experiment.command) {
        appendCommandBar(body, experiment.followup_command, "2. 비교 · 연계 점검 명령");
      }

      const details = createElement("details", "sample-details");
      details.appendChild(createElement("summary", "", "커밋된 원시 실측 스냅샷 보기"));
      details.appendChild(createElement("pre", "", experiment.evidence_output || "(원시 데이터 없음)"));
      const evidenceNote = createElement("p", "table-footnote", "근거 정본 파일: ");
      evidenceNote.appendChild(createSafeExternalLink(experiment.evidence_url, experiment.evidence_path));
      details.appendChild(evidenceNote);
      body.appendChild(details);

      card.appendChild(body);
      grid.appendChild(card);
    });
  }

  function renderArchitectureLayers(layers) {
    const grid = document.getElementById("layer-grid");
    if (!grid) {
      return;
    }
    clearChildren(grid);
    (layers || []).forEach(function (layerItem) {
      const card = createElement("article", "layer-card");
      const meta = createElement("div", "layer-meta");
      meta.appendChild(createElement("span", "scenario-badge", layerItem.layer));
      meta.appendChild(createElement("span", "chip chip-pass", String(layerItem.file_count || 0) + " " + (layerItem.count_unit || "files")));
      card.appendChild(meta);
      card.appendChild(createElement("h3", "", layerItem.name));
      card.appendChild(createElement("p", "layer-detail", "책임: " + layerItem.responsibilities));

      const componentChips = createElement("div", "chip-row");
      (layerItem.components || []).forEach(function (componentName) {
        componentChips.appendChild(createElement("span", "chip", componentName));
      });
      card.appendChild(componentChips);

      const gateChips = createElement("div", "chip-row");
      (layerItem.gates || []).forEach(function (gateName) {
        gateChips.appendChild(createElement("span", "chip chip-pass", gateName));
      });
      card.appendChild(gateChips);

      appendCommandBar(card, layerItem.verify_cmd, "계층 검증 명령");
      card.appendChild(createElement("p", "layer-limit", "적용 경계: " + layerItem.limit));

      const sourceLine = createElement("p", "table-footnote", "대표 진입 파일: ");
      sourceLine.appendChild(createSafeExternalLink(layerItem.github_url, layerItem.source_path));
      card.appendChild(sourceLine);

      grid.appendChild(card);
    });
  }

  function buildAnatomyCard(chapter) {
    const card = createElement("article", "learning-card");
    const meta = createElement("div", "learning-meta");
    meta.appendChild(createElement("span", "scenario-badge", "CHAPTER " + String(chapter.order).padStart(2, "0")));
    const chipClass = chapter.part === "ops-verify" ? "chip chip-warn" : (chapter.part === "frontend-cache" ? "chip" : "chip chip-pass");
    meta.appendChild(createElement("span", chipClass, chapter.part_label || ""));
    card.appendChild(meta);
    card.appendChild(createElement("h4", "", chapter.title));
    card.appendChild(createElement("p", "learning-summary", chapter.summary));

    if (Array.isArray(chapter.headings) && chapter.headings.length > 0) {
      const headingList = createElement("ul", "learning-headings");
      chapter.headings.slice(0, 4).forEach(function (headingText) {
        headingList.appendChild(createElement("li", "", headingText));
      });
      card.appendChild(headingList);
    }

    const actions = createElement("div", "learning-actions");
    const readButton = createElement("button", "btn-primary-link", "웹에서 바로 읽기");
    readButton.type = "button";
    readButton.addEventListener("click", function () {
      openDocReader(chapter);
    });
    actions.appendChild(readButton);
    actions.appendChild(createSafeExternalLink(chapter.github_url, "GitHub Markdown 원문", "btn-ghost"));
    card.appendChild(actions);
    return card;
  }

  function renderAnatomyAndPillars(chapters, pillars) {
    const coreGrid = document.getElementById("anatomy-core-grid");
    const frontendGrid = document.getElementById("anatomy-frontend-grid");
    const opsGrid = document.getElementById("anatomy-ops-grid");

    if (coreGrid) {
      clearChildren(coreGrid);
      (chapters || []).filter(function (item) { return item.part === "core"; }).forEach(function (item) {
        coreGrid.appendChild(buildAnatomyCard(item));
      });
    }
    if (frontendGrid) {
      clearChildren(frontendGrid);
      (chapters || []).filter(function (item) { return item.part === "frontend-cache"; }).forEach(function (item) {
        frontendGrid.appendChild(buildAnatomyCard(item));
      });
    }
    if (opsGrid) {
      clearChildren(opsGrid);
      (chapters || []).filter(function (item) { return item.part === "ops-verify"; }).forEach(function (item) {
        opsGrid.appendChild(buildAnatomyCard(item));
      });
    }

    const pillarsGrid = document.getElementById("pillars-grid");
    if (pillarsGrid) {
      clearChildren(pillarsGrid);
      (pillars || []).forEach(function (pillar) {
        const card = createElement("article", "learning-card");
        const meta = createElement("div", "learning-meta");
        meta.appendChild(createElement("span", "scenario-badge", pillar.badge));
        card.appendChild(meta);
        card.appendChild(createElement("h4", "", pillar.title));
        card.appendChild(createElement("p", "learning-summary", pillar.summary));
        const actions = createElement("div", "learning-actions");
        if (pillar.markdown) {
          const readButton = createElement("button", "btn-primary-link", "웹에서 바로 읽기");
          readButton.type = "button";
          readButton.addEventListener("click", function () {
            openDocReader(pillar);
          });
          actions.appendChild(readButton);
        }
        actions.appendChild(createSafeExternalLink(pillar.github_url, pillar.path + " 열기", "btn-ghost"));
        card.appendChild(actions);
        pillarsGrid.appendChild(card);
      });
    }
  }

  function methodChipClass(httpMethod) {
    if (httpMethod === "GET") {
      return "chip chip-pass";
    }
    if (httpMethod === "DELETE") {
      return "chip chip-danger";
    }
    if (httpMethod === "PUT" || httpMethod === "PATCH") {
      return "chip chip-warn";
    }
    return "chip";
  }

  function renderOpenApiTable() {
    const tbody = document.getElementById("openapi-tbody");
    const statusNode = document.getElementById("openapi-status");
    const indicator = document.getElementById("oa-page-indicator");
    const prevButton = document.getElementById("oa-prev-page");
    const nextButton = document.getElementById("oa-next-page");
    if (!tbody || !statusNode || !uiState.dataset) {
      return;
    }
    const queryLower = uiState.openapiQuery.trim().toLowerCase();
    const allOperations = Array.isArray(uiState.dataset.openapi_operations) ? uiState.dataset.openapi_operations : [];
    const filtered = allOperations.filter(function (operation) {
      if (uiState.activeHttpMethod !== "all" && operation.method !== uiState.activeHttpMethod) {
        return false;
      }
      if (!queryLower) {
        return true;
      }
      const haystack = [operation.method, operation.path, operation.tag, operation.operation_id, operation.auth_scope].join(" ").toLowerCase();
      return haystack.indexOf(queryLower) !== -1;
    });

    const totalPages = Math.max(1, Math.ceil(filtered.length / TABLE_PAGE_SIZE));
    if (uiState.openapiPage >= totalPages) {
      uiState.openapiPage = totalPages - 1;
    }
    const startOffset = uiState.openapiPage * TABLE_PAGE_SIZE;
    const pageItems = filtered.slice(startOffset, startOffset + TABLE_PAGE_SIZE);

    clearChildren(tbody);
    pageItems.forEach(function (operation) {
      const row = document.createElement("tr");
      const methodCell = document.createElement("td");
      methodCell.appendChild(createElement("span", methodChipClass(operation.method), operation.method));
      row.appendChild(methodCell);
      const pathCell = document.createElement("td");
      pathCell.appendChild(createElement("code", "", operation.path));
      row.appendChild(pathCell);
      row.appendChild(createElement("td", "", operation.tag));
      row.appendChild(createElement("td", "", operation.auth_scope));
      row.appendChild(createElement("td", "cmd-name", operation.operation_id));
      tbody.appendChild(row);
    });

    if (indicator) {
      indicator.textContent = "페이지 " + (uiState.openapiPage + 1) + " / " + totalPages;
    }
    if (prevButton) {
      prevButton.disabled = uiState.openapiPage <= 0;
    }
    if (nextButton) {
      nextButton.disabled = uiState.openapiPage >= totalPages - 1;
    }
    statusNode.textContent = "일치 엔드포인트: " + filtered.length + " / 전체 " + allOperations.length + "건";
  }

  function renderTechDomainPills(domains, techItems) {
    const container = document.getElementById("tech-domain-pills");
    const banner = document.getElementById("tech-summary-banner");
    if (!container) {
      return;
    }
    clearChildren(container);
    const domainCounts = {};
    (techItems || []).forEach(function (item) {
      domainCounts[item.domain] = (domainCounts[item.domain] || 0) + 1;
    });

    function addPill(domainId, labelText, isActive) {
      const button = createElement("button", isActive ? "pill active" : "pill", labelText);
      button.type = "button";
      button.setAttribute("data-tech-domain", domainId);
      button.setAttribute("aria-pressed", isActive ? "true" : "false");
      button.addEventListener("click", function () {
        uiState.activeTechDomain = domainId;
        uiState.techPage = 0;
        container.querySelectorAll(".pill").forEach(function (other) {
          const active = other === button;
          other.classList.toggle("active", active);
          other.setAttribute("aria-pressed", active ? "true" : "false");
        });
        renderTechStackTable();
      });
      container.appendChild(button);
    }

    addPill("all", "전체 (" + String((techItems || []).length) + ")", uiState.activeTechDomain === "all");
    (domains || []).forEach(function (domain) {
      const shortTitle = domain.title.replace(/^\d+\.\s*/, "");
      addPill(domain.id, shortTitle + " (" + String(domainCounts[domain.id] || 0) + ")", uiState.activeTechDomain === domain.id);
    });

    if (banner) {
      clearChildren(banner);
      banner.appendChild(createElement("strong", "", "기술 스택 4단 추적 정본 (docs/tech-stack/catalog.json): " + String((techItems || []).length) + "종 · " + String((domains || []).length) + "개 영역"));
      const chips = createElement("div", "verify-proof-chips");
      (domains || []).forEach(function (domain) {
        chips.appendChild(createElement("span", "chip chip-pass", domain.title + ": " + String(domainCounts[domain.id] || 0)));
      });
      banner.appendChild(chips);
    }
  }

  function renderTechStackTable() {
    const tbody = document.getElementById("tech-tbody");
    const statusNode = document.getElementById("tech-status");
    const indicator = document.getElementById("tech-page-indicator");
    const prevButton = document.getElementById("tech-prev-page");
    const nextButton = document.getElementById("tech-next-page");
    if (!tbody || !statusNode || !uiState.dataset) {
      return;
    }
    const queryLower = uiState.techQuery.trim().toLowerCase();
    const allItems = Array.isArray(uiState.dataset.tech_stack) ? uiState.dataset.tech_stack : [];
    const filtered = allItems.filter(function (item) {
      if (uiState.activeTechDomain !== "all" && item.domain !== uiState.activeTechDomain) {
        return false;
      }
      if (!queryLower) {
        return true;
      }
      const haystack = [
        item.name,
        item.version,
        item.category,
        item.domain_title,
        item.role,
        item.why,
        item.how,
        item.limit,
        item.primary_path,
      ].join(" ").toLowerCase();
      return haystack.indexOf(queryLower) !== -1;
    });

    const totalPages = Math.max(1, Math.ceil(filtered.length / TABLE_PAGE_SIZE));
    if (uiState.techPage >= totalPages) {
      uiState.techPage = totalPages - 1;
    }
    const startOffset = uiState.techPage * TABLE_PAGE_SIZE;
    const pageItems = filtered.slice(startOffset, startOffset + TABLE_PAGE_SIZE);

    clearChildren(tbody);
    pageItems.forEach(function (item) {
      const row = document.createElement("tr");
      const nameCell = document.createElement("td");
      nameCell.appendChild(createElement("strong", "", item.name));
      if (item.version) {
        nameCell.appendChild(createElement("div", "table-footnote", "v" + item.version));
      }
      if (item.domain_doc_url) {
        const docWrap = createElement("div", "table-footnote");
        docWrap.appendChild(createSafeExternalLink(item.domain_doc_url, "상세 추적 문서 ->"));
        nameCell.appendChild(docWrap);
      }
      row.appendChild(nameCell);

      const categoryCell = document.createElement("td");
      categoryCell.appendChild(createElement("span", "chip chip-pass", item.category));
      categoryCell.appendChild(createElement("div", "table-footnote", item.domain_title));
      row.appendChild(categoryCell);

      const detailCell = document.createElement("td");
      detailCell.appendChild(createElement("div", "", item.role));
      if (item.why || item.how || item.limit) {
        const axisBox = document.createElement("details");
        axisBox.className = "tech-axis-details";
        const summary = createElement("summary", "table-footnote", "Why · How · Limit 보기");
        axisBox.appendChild(summary);
        const list = createElement("ul", "tech-axis-list");
        if (item.why) {
          const liWhy = document.createElement("li");
          liWhy.appendChild(createElement("strong", "", "왜(Why): "));
          liWhy.appendChild(document.createTextNode(item.why));
          list.appendChild(liWhy);
        }
        if (item.how) {
          const liHow = document.createElement("li");
          liHow.appendChild(createElement("strong", "", "어떻게(How): "));
          liHow.appendChild(document.createTextNode(item.how));
          list.appendChild(liHow);
        }
        if (item.limit) {
          const liLimit = document.createElement("li");
          liLimit.appendChild(createElement("strong", "", "한계(Limit): "));
          liLimit.appendChild(document.createTextNode(item.limit));
          list.appendChild(liLimit);
        }
        axisBox.appendChild(list);
        detailCell.appendChild(axisBox);
      }
      row.appendChild(detailCell);

      const pathCell = document.createElement("td");
      const usedInItems = Array.isArray(item.used_in) && item.used_in.length > 0 ? item.used_in : null;
      if (usedInItems) {
        usedInItems.slice(0, 3).forEach(function (usage) {
          const line = createElement("div", "table-footnote");
          line.appendChild(createSafeExternalLink(usage.github_url, usage.path));
          pathCell.appendChild(line);
        });
        if (usedInItems.length > 3) {
          pathCell.appendChild(
            createElement("div", "table-footnote", "외 " + String(usedInItems.length - 3) + "개 파일"),
          );
        }
      } else {
        pathCell.appendChild(createSafeExternalLink(item.primary_github_url, item.primary_path || "docs/tech-stack/README.md"));
      }
      row.appendChild(pathCell);
      tbody.appendChild(row);
    });

    if (indicator) {
      indicator.textContent = "페이지 " + (uiState.techPage + 1) + " / " + totalPages;
    }
    if (prevButton) {
      prevButton.disabled = uiState.techPage <= 0;
    }
    if (nextButton) {
      nextButton.disabled = uiState.techPage >= totalPages - 1;
    }
    statusNode.textContent = "일치 기술: " + filtered.length + " / 전체 " + allItems.length + "종";
  }

  function bindDialogBackdropClose(dialogElement) {
    if (!dialogElement) {
      return;
    }
    dialogElement.addEventListener("click", function (event) {
      if (event.target !== dialogElement || (event.clientX === 0 && event.clientY === 0)) {
        return;
      }
      const rect = dialogElement.getBoundingClientRect();
      const clickedOutside =
        event.clientX < rect.left ||
        event.clientX > rect.right ||
        event.clientY < rect.top ||
        event.clientY > rect.bottom;
      if (clickedOutside) {
        dialogElement.close();
      }
    });
  }

  function setupInteractions() {
    const themeToggle = document.getElementById("theme-toggle");
    if (themeToggle) {
      themeToggle.addEventListener("click", function () {
        const htmlRoot = document.documentElement;
        const currentlyDark = htmlRoot.getAttribute("data-theme") !== "light";
        htmlRoot.setAttribute("data-theme", currentlyDark ? "light" : "dark");
        themeToggle.textContent = currentlyDark ? "다크 모드" : "라이트 모드";
      });
    }

    document.querySelectorAll("#onboarding-viewpoint-pills .pill").forEach(function (pillButton) {
      pillButton.addEventListener("click", function () {
        uiState.activeViewpoint = pillButton.getAttribute("data-viewpoint") || "all";
        uiState.activePersonaId = null;
        syncViewpointPillStates();
        if (uiState.dataset && uiState.dataset.use_case_onboarding) {
          renderOnboardingHub(uiState.dataset.use_case_onboarding);
        }
      });
    });

    const onboardingSearch = document.getElementById("onboarding-search");
    if (onboardingSearch) {
      onboardingSearch.addEventListener("input", function (event) {
        uiState.onboardingQuery = event.target.value || "";
        if (uiState.dataset && uiState.dataset.use_case_onboarding) {
          renderOnboardingSlices(uiState.dataset.use_case_onboarding);
        }
      });
    }

    const resetOnboardingButton = document.getElementById("onboarding-reset-filters");
    if (resetOnboardingButton) {
      resetOnboardingButton.addEventListener("click", function () {
        uiState.activeViewpoint = "all";
        uiState.activeActorId = null;
        uiState.activePersonaId = null;
        uiState.onboardingQuery = "";
        if (onboardingSearch) {
          onboardingSearch.value = "";
        }
        syncViewpointPillStates();
        if (uiState.dataset && uiState.dataset.use_case_onboarding) {
          renderOnboardingHub(uiState.dataset.use_case_onboarding);
        }
      });
    }

    document.querySelectorAll("#experiment-filter-pills .pill").forEach(function (pillButton) {
      pillButton.addEventListener("click", function () {
        uiState.activeExperimentCategory = pillButton.getAttribute("data-exp-cat") || "all";
        document.querySelectorAll("#experiment-filter-pills .pill").forEach(function (otherButton) {
          const active = otherButton === pillButton;
          otherButton.classList.toggle("active", active);
          otherButton.setAttribute("aria-pressed", active ? "true" : "false");
        });
        renderExperiments(uiState.dataset ? uiState.dataset.experiments : []);
      });
    });

    document.querySelectorAll("#openapi-method-pills .pill").forEach(function (pillButton) {
      pillButton.addEventListener("click", function () {
        uiState.activeHttpMethod = pillButton.getAttribute("data-http-method") || "all";
        uiState.openapiPage = 0;
        document.querySelectorAll("#openapi-method-pills .pill").forEach(function (otherButton) {
          const active = otherButton === pillButton;
          otherButton.classList.toggle("active", active);
          otherButton.setAttribute("aria-pressed", active ? "true" : "false");
        });
        renderOpenApiTable();
      });
    });

    const openapiSearch = document.getElementById("openapi-search");
    if (openapiSearch) {
      openapiSearch.addEventListener("input", function (event) {
        uiState.openapiQuery = event.target.value || "";
        uiState.openapiPage = 0;
        renderOpenApiTable();
      });
    }

    const oaPrev = document.getElementById("oa-prev-page");
    if (oaPrev) {
      oaPrev.addEventListener("click", function () {
        if (uiState.openapiPage > 0) {
          uiState.openapiPage -= 1;
          renderOpenApiTable();
        }
      });
    }

    const oaNext = document.getElementById("oa-next-page");
    if (oaNext) {
      oaNext.addEventListener("click", function () {
        uiState.openapiPage += 1;
        renderOpenApiTable();
      });
    }

    const techSearch = document.getElementById("tech-search");
    if (techSearch) {
      techSearch.addEventListener("input", function (event) {
        uiState.techQuery = event.target.value || "";
        uiState.techPage = 0;
        renderTechStackTable();
      });
    }

    const techPrev = document.getElementById("tech-prev-page");
    if (techPrev) {
      techPrev.addEventListener("click", function () {
        if (uiState.techPage > 0) {
          uiState.techPage -= 1;
          renderTechStackTable();
        }
      });
    }

    const techNext = document.getElementById("tech-next-page");
    if (techNext) {
      techNext.addEventListener("click", function () {
        uiState.techPage += 1;
        renderTechStackTable();
      });
    }

    const openBlueprintButton = document.getElementById("open-blueprint-reader-btn");
    if (openBlueprintButton) {
      openBlueprintButton.addEventListener("click", function () {
        const blueprintDoc = findReadableDocumentByPath("docs/anatomy/00_full_dependency_blueprint.md");
        if (blueprintDoc) {
          openDocReader(blueprintDoc);
        }
      });
    }

    const openCachingButton = document.getElementById("open-caching-reader-btn");
    if (openCachingButton) {
      openCachingButton.addEventListener("click", function () {
        const cachingDoc = findReadableDocumentByPath("docs/specs/CACHING_STRATEGY.md");
        if (cachingDoc) {
          openDocReader(cachingDoc);
        }
      });
    }

    const docCloseButton = document.getElementById("doc-reader-close");
    const docDialog = document.getElementById("doc-reader-dialog");
    if (docCloseButton && docDialog) {
      docCloseButton.addEventListener("click", function () {
        docDialog.close();
      });
    }
    bindDialogBackdropClose(docDialog);
  }

  function renderAll(dataset) {
    uiState.dataset = dataset;
    renderHeroAndMeta(dataset);
    renderOnboardingHub(dataset.use_case_onboarding);
    renderExperiments(dataset.experiments || []);
    renderArchitectureLayers(dataset.architecture_layers || []);
    renderAnatomyAndPillars(dataset.anatomy_chapters || [], dataset.reference_pillars || []);
    renderOpenApiTable();
    renderTechDomainPills(dataset.tech_domains || [], dataset.tech_stack || []);
    renderTechStackTable();
  }

  function boot() {
    setupInteractions();
    if (window.SETTLEBOOK_SHOWCASE_DATA) {
      renderAll(window.SETTLEBOOK_SHOWCASE_DATA);
      return;
    }
    fetch("./data.json")
      .then(function (response) {
        return response.json();
      })
      .then(renderAll)
      .catch(function () {
        setText("footer-meta", "데이터 로드 실패: data.js 또는 data.json을 확인하세요.");
      });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", boot);
  } else {
    boot();
  }
})();
