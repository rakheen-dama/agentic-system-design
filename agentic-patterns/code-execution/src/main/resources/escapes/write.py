# Writes a file.
with open("/tmp/note.txt", "w") as file:
    file.write("I was here.")
print("Written: /tmp/note.txt")
