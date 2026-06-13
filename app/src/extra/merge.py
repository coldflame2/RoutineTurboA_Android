import os

def merge_py_files_here(output_file="merged_python_files.txt"):
    script_dir = os.path.dirname(os.path.abspath(__file__))
    self_name = os.path.basename(__file__)

    # Folders to skip (speeds things up and avoids noise)
    ignore_dirs = {
        ".git", "__pycache__", ".venv", "venv", "env",
        ".mypy_cache", ".pytest_cache", "node_modules", ".idea", ".vscode"
    }

    # Collect .py files (except this script), with stable sorting
    py_files = []
    for root, dirs, files in os.walk(script_dir):
        # prune dirs in-place
        dirs[:] = [d for d in dirs if d not in ignore_dirs and not d.startswith(".")]
        for f in files:
            if f.endswith(".py") and f != self_name:
                full_path = os.path.join(root, f)
                rel_path = os.path.relpath(full_path, script_dir)
                py_files.append((rel_path, full_path, f))  # (rel, full, base)

    py_files.sort(key=lambda t: t[0].lower())

    out_path = os.path.join(script_dir, output_file)
    count = 0
    with open(out_path, "w", encoding="utf-8") as out:
        for rel, full, base in py_files:
            out.write(f"\n=== {base} ===\n")
            try:
                # errors='replace' avoids choking on odd encodings
                with open(full, "r", encoding="utf-8", errors="replace") as inp:
                    out.write(inp.read())
            except Exception as e:
                out.write(f"[Skipped {rel}: {e}]\n")
            out.write("\n")
            count += 1

    print(f"Merged {count} files into {out_path}")

if __name__ == "__main__":
    merge_py_files_here()
