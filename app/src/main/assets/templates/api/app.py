"""{{name}}: an API with Flask."""

from flask import Flask, jsonify, request

app = Flask(__name__)
notes = []  # in memory: they are lost when the server stops


@app.get("/")
def home():
    return jsonify(name="{{name}}", notes="/notes")


@app.get("/notes")
def list_notes():
    return jsonify(notes)


@app.post("/notes")
def add_note():
    data = request.get_json(silent=True) or {}
    text = str(data.get("text", "")).strip()
    if not text:
        return jsonify(error="Send a JSON with a text"), 400
    note = {"id": len(notes) + 1, "text": text}
    notes.append(note)
    return jsonify(note), 201


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=5000)
