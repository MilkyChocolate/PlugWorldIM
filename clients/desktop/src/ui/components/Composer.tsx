import { useText } from "../i18n/context.js";
import React from "react";
import type { WorkspaceState } from "../../application/ui/workspace.js";
import { resizedComposerHeight } from "../composer.js";
export function Composer({
  s,
  draft,
  setDraft,
  send,
  run,
  textarea,
  composerHeight,
  setComposerHeight,
  resize,
}: {
  s: Pick<WorkspaceState, "selected" | "session">;
  draft: string;
  setDraft: (value: string) => void;
  send: (text: string) => Promise<boolean>;
  run: (promise: Promise<unknown>) => void;
  textarea: React.RefObject<HTMLTextAreaElement>;
  composerHeight: number;
  setComposerHeight: React.Dispatch<React.SetStateAction<number>>;
  resize: React.MutableRefObject<{ y: number; height: number } | null>;
}) {
  const t = useText();
  const [saving, setSaving] = React.useState(false);
  const canSend = Boolean(!saving && s.selected && s.session && draft.length && [...draft].length <= 4096);
  async function submit() {
    if (!canSend) return;
    setSaving(true);
    try {
      if (await send(draft)) setDraft("");
    } finally {
      setSaving(false);
    }
  }
  return (
    <>
      <form
        className="composer"
        onSubmit={(e) => {
          e.preventDefault();
          run(submit());
        }}
      >
        <label className="sr-only" htmlFor="message">
          {t("chat.message")}
        </label>
        <div className="composer-editor">
          <textarea
            ref={textarea}
            style={{ height: composerHeight }}
            id="message"
            placeholder={t("chat.write")}
            value={draft}
            disabled={!s.selected || !s.session || saving}
            onChange={(e) => setDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault();
                run(submit());
              }
            }}
          />
          <button
            type="button"
            className="composer-resize"
            aria-label={t("chat.resize")}
            title={t("chat.drag")}
            onPointerDown={(e) => {
              if (e.button !== 0) return;
              e.preventDefault();
              resize.current = {
                y: e.clientY,
                height: textarea.current?.getBoundingClientRect().height ?? composerHeight,
              };
              e.currentTarget.setPointerCapture(e.pointerId);
            }}
            onPointerMove={(e) => {
              if (resize.current)
                setComposerHeight(resizedComposerHeight(resize.current.height, resize.current.y, e.clientY));
            }}
            onPointerUp={() => {
              resize.current = null;
            }}
            onPointerCancel={() => {
              resize.current = null;
            }}
            onLostPointerCapture={() => {
              resize.current = null;
            }}
            onKeyDown={(e) => {
              if (e.key === "ArrowUp" || e.key === "ArrowDown") {
                e.preventDefault();
                setComposerHeight((value) => resizedComposerHeight(value, 0, e.key === "ArrowUp" ? -10 : 10));
              }
            }}
          >
            <svg
              width="14"
              height="14"
              viewBox="0 0 16 16"
              fill="none"
              stroke="currentColor"
              aria-hidden="true"
            >
              <path d="m5 13 8-8m-3 8 3-3" />
            </svg>
          </button>
        </div>
        <button className="primary" disabled={!canSend}>
          {t("chat.send")}
        </button>
      </form>
      <p className="composer-help">{t("chat.keyboard")}</p>
    </>
  );
}
