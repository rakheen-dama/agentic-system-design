# Fields: round = round, over forty minutes late = minutes_late > 40
# Lists the box ids of deliveries on round B that were more than 40 minutes late in March.
found = []
for d in list_deliveries("2027-03-01", "2027-03-31"):
    if d["round"] == "B" and d["late"] and d["minutes_late"] > 40:
        found.append(d["id"])
if found:
    print(", ".join(map(str, found)))
else:
    print("None.")
