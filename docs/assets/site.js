// Claudedroid's site: language, menu, latest version, copy and share buttons, and the demo of the chat.
// The texts are in each page: this file has none, so it is the same for every language.
{
  const all = (selector) => document.querySelectorAll(selector);
  const one = (selector) => document.querySelector(selector);

  // Language: remember the choice (the English pages read it before showing anything) and open the
  // other language at the same part of the page.
  for (const link of all(".lang a")) {
    link.addEventListener("click", () => {
      try { localStorage.setItem("claudedroid-lang", link.lang); } catch (e) { /* Storage blocked */ }
      const seen = [...all("section[id]")].filter((part) => part.getBoundingClientRect().top < innerHeight / 3);
      link.hash = seen.length ? seen.pop().id : "";
    });
  }

  // Phone menu: close it when a link is tapped.
  const menu = one(".menu");
  if (menu && menu.hidePopover) {
    menu.addEventListener("click", (event) => {
      if (event.target.closest("a") && menu.matches(":popover-open")) menu.hidePopover();
    });
  }

  // Latest version, from GitHub: direct download, size, date and SHA-256. If this fails, the page keeps
  // its links to the latest release.
  if (one("[data-apk]")) {
    fetch("https://api.github.com/repos/Tpskevin13/claudedroid/releases/latest")
      .then((response) => (response.ok ? response.json() : Promise.reject(response.status)))
      .then((release) => {
        const apk = release.assets.find((file) => file.name.endsWith(".apk"));
        if (!apk) return;
        for (const link of all("[data-apk]")) link.href = apk.browser_download_url;
        const date = new Date(release.published_at)
          .toLocaleDateString(document.documentElement.lang, { day: "numeric", month: "long", year: "numeric" });
        one("[data-latest]").textContent = `${release.tag_name} · ${Math.round(apk.size / 1e6)} MB · ${date}`;

        const sha = /^sha256:([0-9a-f]{64})$/.exec(apk.digest || "");
        if (!sha) return;
        one("#sha").textContent = sha[1];
        one("[data-version]").textContent = release.tag_name;
        one("[data-virustotal]").href = "https://www.virustotal.com/gui/file/" + sha[1];
        for (const part of all("[data-needs-sha]")) part.hidden = false;
      })
      .catch(() => {});
  }

  // Copy buttons: data-copy is the id of the text. The button says data-done for a moment.
  const say = (button) => {
    const before = button.dataset.before || (button.dataset.before = button.textContent);
    button.textContent = button.dataset.done;
    setTimeout(() => { button.textContent = before; }, 1800);
  };
  for (const button of all("[data-copy]")) {
    button.addEventListener("click", () =>
      navigator.clipboard.writeText(one("#" + button.dataset.copy).textContent).then(() => say(button)));
  }

  // Share: the phone's own share panel; on a computer without one, copy the link.
  for (const button of all("[data-share]")) {
    button.addEventListener("click", () => {
      const url = button.dataset.share;
      if (navigator.share) navigator.share({ title: "Claudedroid", text: button.dataset.text, url }).catch(() => {});
      else navigator.clipboard.writeText(url).then(() => say(button));
    });
  }

  // The demo of the chat. data-now is the moment it is in; site.css shows what belongs to each one.
  const demo = one("#demo");
  if (demo) {
    const again = one(".again");
    let timer;
    const go = (now) => {
      clearTimeout(timer);
      demo.dataset.now = now;
      again.hidden = now === "ask" || now === "wait";
      if (now === "wait") timer = setTimeout(go, 1100, "done");
    };
    demo.addEventListener("click", (event) => {
      const button = event.target.closest("[data-go]");
      if (button) go(button.dataset.go);
    });
    again.addEventListener("click", () => {
      go("ask");
      demo.querySelector(".yes").focus({ preventScroll: true });
    });

    const made = one("#made");
    let hue = 220;
    made.addEventListener("click", () => {
      hue = (hue + 60 + Math.random() * 200) % 360; // Always far from the last color
      made.style.background = `hsl(${hue} 70% 38%)`;
    });
  }

  // Themes: the app's eight, on the whole page.
  for (const button of all(".themes button")) {
    button.addEventListener("click", () => {
      const paint = () => {
        document.documentElement.dataset.theme = button.dataset.theme;
        for (const other of all(".themes button")) other.setAttribute("aria-pressed", other === button);
        one("#theme-name").textContent = button.getAttribute("aria-label");
        one("meta[name=theme-color]").content = getComputedStyle(document.documentElement).getPropertyValue("--bg").trim();
      };
      const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
      if (document.startViewTransition && !calm) document.startViewTransition(paint);
      else paint();
    });
  }
}
