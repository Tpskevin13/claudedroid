// The reviews: reads and writes the "reviews" table of Supabase (supabase/reviews.sql) and signs in with GitHub.
// The home page has only the list, with the latest ones; the form is in reviews.html. The texts are in each page: this file has none, so it is the same for every language.
{
  // Both are public: the permissions are in the database. Never put the "secret" or "service_role" key here.
  const SUPABASE_URL = "https://cynoezvutnfabaxwpnqt.supabase.co";
  const SUPABASE_KEY = "sb_publishable_BarbByUeoBCgJpFbRE97AA_ob0fQE4Q";

  const one = (selector) => document.querySelector(selector);
  const form = one("#review"); // Not on the home page
  const status = one("#status");
  const lang = document.documentElement.lang.slice(0, 2);
  const page = location.origin + location.pathname;
  const say = (what) => { status.textContent = what ? status.dataset[what] : ""; };

  // The session: { token, id, name, until }. It lasts an hour and ends when the tab is closed.
  let session = null;
  const keep = (value) => {
    session = value;
    try {
      if (value) sessionStorage.setItem("claudedroid-review", JSON.stringify(value));
      else sessionStorage.removeItem("claudedroid-review");
    } catch (e) { /* Storage blocked: it lasts until the page is closed */ }
    one("#signed-out").hidden = !!value;
    form.hidden = !value;
    if (value) one("#who").textContent = value.name;
  };

  const call = async (path, options = {}) => {
    const headers = { apikey: SUPABASE_KEY, "Content-Type": "application/json", ...options.headers };
    if (session) headers.Authorization = "Bearer " + session.token;
    const response = await fetch(SUPABASE_URL + path, { ...options, headers });
    if (!response.ok) throw Object.assign(new Error(await response.text()), { status: response.status });
    const text = await response.text();
    return text ? JSON.parse(text) : null;
  };

  // ---------- The list ----------

  const stars = (rating) => "★".repeat(rating) + "☆".repeat(5 - rating);

  const show = (reviews) => {
    const list = one("#list");
    list.replaceChildren(...reviews.slice(0, list.dataset.max).map((review) => {
      const item = one("#item").content.cloneNode(true);
      const author = item.querySelector("a");
      author.textContent = review.author;
      author.href = "https://github.com/" + encodeURIComponent(review.author);
      item.querySelector(".rating").textContent = stars(review.rating);
      item.querySelector(".rating").setAttribute("aria-label", review.rating + "/5");
      item.querySelector("time").textContent = new Date(review.updated_at)
        .toLocaleDateString(document.documentElement.lang, { day: "numeric", month: "long", year: "numeric" });
      item.querySelector("time").dateTime = review.updated_at;
      const body = item.querySelector(".body");
      body.textContent = review.body; // Never innerHTML: other people write it
      body.lang = review.lang;
      return item;
    }));
    const summary = one("#summary");
    summary.hidden = !reviews.length;
    one("#empty").hidden = !!reviews.length;
    if (!reviews.length) return;
    const average = reviews.reduce((sum, review) => sum + review.rating, 0) / reviews.length;
    summary.textContent = summary.dataset.text
      .replace("{average}", average.toLocaleString(document.documentElement.lang, { maximumFractionDigits: 1 }))
      .replace("{count}", reviews.length);
  };

  const load = async () => {
    try {
      const reviews = await call("/rest/v1/reviews?select=user_id,author,rating,body,lang,updated_at&order=updated_at.desc");
      one("#failed").hidden = true;
      show(reviews);
      if (!form) return;
      // Someone who already wrote one changes it
      const mine = session && reviews.find((review) => review.user_id === session.id);
      one("#delete").hidden = !mine;
      if (mine) {
        form.rating.value = mine.rating;
        form.body.value = mine.body;
      }
    } catch (e) {
      if (e.status === 401 && session) { // The session ended: read as a visitor
        keep(null);
        say("expired");
        return load();
      }
      one("#failed").hidden = false;
    } finally {
      one("#loading").hidden = true;
    }
  };

  if (form) {
    // ---------- Signing in (OAuth with PKCE: the code GitHub's page returns is useless without the verifier) ----------

    const base64url = (bytes) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=/g, "");

    one("#sign-in").addEventListener("click", async () => {
      const verifier = base64url(crypto.getRandomValues(new Uint8Array(48)));
      try { localStorage.setItem("claudedroid-verifier", verifier); } catch (e) { return say("error"); }
      const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
      location.href = SUPABASE_URL + "/auth/v1/authorize?" + new URLSearchParams({
        provider: "github", redirect_to: page,
        code_challenge: base64url(new Uint8Array(hash)), code_challenge_method: "s256",
      });
    });

    const comeBack = async () => {
      const answer = new URLSearchParams(location.search);
      if (!answer.has("code") && !answer.has("error")) return;
      history.replaceState(null, "", page);
      try {
        const verifier = localStorage.getItem("claudedroid-verifier");
        localStorage.removeItem("claudedroid-verifier");
        if (!answer.has("code") || !verifier) return say("error");
        const login = await call("/auth/v1/token?grant_type=pkce", {
          method: "POST", body: JSON.stringify({ auth_code: answer.get("code"), code_verifier: verifier }),
        });
        keep({
          token: login.access_token, id: login.user.id, name: login.user.user_metadata.user_name,
          until: Date.now() + login.expires_in * 1000,
        });
      } catch (e) { say("error"); }
    };

    one("#sign-out").addEventListener("click", () => {
      call("/auth/v1/logout?scope=local", { method: "POST" }).catch(() => {});
      keep(null);
      form.reset();
      one("#star").hidden = true;
      say("");
    });

    // ---------- Writing ----------

    const change = async (path, options, done) => {
      const buttons = form.querySelectorAll("button");
      for (const button of buttons) button.disabled = true;
      one("#star").hidden = true;
      say("");
      try {
        await call("/rest/v1/reviews" + path, options);
        say(done);
        await load();
        return true;
      } catch (e) {
        if (e.status === 401) keep(null);
        say(e.status === 401 ? "expired" : "error");
      } finally {
        for (const button of buttons) button.disabled = false;
      }
    };

    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      const rating = Number(form.rating.value);
      const saved = await change("?on_conflict=user_id", {
        method: "POST", headers: { Prefer: "resolution=merge-duplicates,return=minimal" },
        body: JSON.stringify({ rating, body: form.body.value.trim(), lang }),
      }, "saved");
      // Only a link to the repository: starring it from here would need permission to write to the person's repositories
      if (saved && rating >= 3) one("#star").hidden = false;
    });

    one("#delete").addEventListener("click", async () => {
      if (!confirm(form.dataset.confirm)) return;
      if (await change("?user_id=eq." + session.id, { method: "DELETE" }, "deleted")) form.reset();
    });

    // ---------- Start ----------

    try {
      const saved = JSON.parse(sessionStorage.getItem("claudedroid-review"));
      if (saved && saved.until > Date.now()) keep(saved);
    } catch (e) { /* Storage blocked */ }
    comeBack().then(load);
  } else load();
}
