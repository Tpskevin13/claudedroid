"""{{name}}: a Telegram bot. It only needs Python, no packages."""

import json
import os
import time
import urllib.error
import urllib.request


def answer(text):
    """What the bot says to a message: this is the part to change."""
    if text == "/start":
        return "Hi! Write me something."
    return f"You wrote: {text}"


def load_env(path=".env"):
    """Reads KEY=value lines, so the token stays out of the code."""
    if not os.path.exists(path):
        return
    with open(path, encoding="utf-8") as file:
        for line in file:
            key, equals, value = line.strip().partition("=")
            if equals and not key.startswith("#"):
                os.environ.setdefault(key.strip(), value.strip())


def call(token, method, **params):
    request = urllib.request.Request(
        f"https://api.telegram.org/bot{token}/{method}",
        data=json.dumps(params).encode(),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=70) as response:
        return json.load(response)["result"]


def main():
    load_env()
    token = os.environ.get("BOT_TOKEN")
    if not token:
        raise SystemExit("Write the bot's token in a file named .env, like in .env.example")
    print("The bot is listening. Ctrl+C to stop it.")
    offset = 0
    while True:
        try:
            updates = call(token, "getUpdates", offset=offset, timeout=60)
            for update in updates:
                offset = update["update_id"] + 1
                message = update.get("message", {})
                if "text" in message:
                    call(token, "sendMessage", chat_id=message["chat"]["id"], text=answer(message["text"]))
        except urllib.error.HTTPError as error:
            if error.code in (401, 404):
                raise SystemExit("Telegram does not know this token.")
            print(f"Telegram answered {error.code}, trying again")
            time.sleep(5)
        except OSError as error:
            print(f"No connection ({error}), trying again")
            time.sleep(5)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
