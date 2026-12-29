# Sinhala wording on the tablet

The tablet's Sinhala text is in `app/src/main/res/values-si/strings.xml` (English in `values/strings.xml`, same names).
It is written the way storekeepers speak at the sites: short everyday Sinhala, with the English words people already
use on the job written in Sinhala letters. Printed slips stay in English.

Please check these words with two or three storekeepers before the pilot. To change a word, edit it in
`values-si/strings.xml` (search for the Sinhala word) and rebuild; no code changes are needed.

## Words to check

| English | Sinhala used | Why, and the other choice |
| --- | --- | --- |
| Give fuel | ඉන්ධන දෙන්න | Plain verb, as the button says what to do |
| Add fuel (fuel arrived) | ඉන්ධන භාරගන්න | "Receive fuel". Other choice: ඉන්ධන එකතු කරන්න ("add fuel"), closer to the English |
| Filling station (outside) | ෂෙඩ් | What people say at the sites. Formal: පිරවුම්හල. If the office prefers it, change `outside_*`, `station_*`, `photo_station_receipt` |
| Recorded stock (book stock) | පොතේ ස්ටොක් | "Stock in the book". Other choice: වාර්තාගත ස්ටොක් (formal) |
| Uploaded / sent to the office | ඔෆිස් එකට ගියා | Storekeepers think of the server as "the office" |
| Slip (GIN, GRN) | ස්ලිප් | The printed slip. Other choice: බිල්පත |
| Storekeeper | ගබඩා භාරකරු | Formal but well known. Other choice: ස්ටෝර් කීපර් |
| Supervisor | සුපවයිසර් | Loanword everyone uses |
| Admin | ඇඩ්මින් | Loanword; the person who checks alerts in the admin app |
| Driver / Operator / Helper | රියදුරු / ඔපරේටර් / හෙල්පර් | Job titles on the sign screen |
| Bowser | බවුසරය | Loanword used on sites |
| Site | සයිට් | Loanword used on sites. Formal: වැඩබිම |
| Barrel | බැරල් | Loanword |
| Seal (on a barrel) | සීල් | Loanword |
| Dip (measure a barrel) | ඩිප් කරලා | Loanword; used in "dip these barrels" |
| Check stock (count) | ස්ටොක් මනින්න | "Measure stock" |
| Past slips | කලින් ස්ලිප් | |
| Delivery note | ඩිලිවරි නෝට් | Loanword |
| In transit | එන ගමන් | "On the way" |
| Save and print | සේව් කරලා ප්‍රින්ට් කරන්න | Loanwords people see on phones |
| Sign | අත්සන් කරන්න | |
| Sign in / Sign out | ඇතුළු වන්න / පිට වන්න | |
| Scan | ස්කෑන් කරන්න | Loanword |
| PIN | PIN අංකය | |
| Pump meter reading (start / end of day) | පොම්ප මීටර් කියවීම (උදේ / හවස) | "Morning / evening" instead of "start / end of day" |
| Company / Rented (vehicle) | සමාගමේ / කුලියට | |
| Odometer (km) / Machine hours | ඔඩෝමීටරය (කි.මී.) / යන්ත්‍ර පැය | |
| Other work | වෙනත් වැඩ | New (28 Dec): the line on Home for the jobs done once in a while |
| 2 deliveries on the way | ඩිලිවරි 2 ක් එන ගමන් | New (28 Dec) |
| Search by number | නම්බර් එකෙන් හොයන්න | New (28 Dec) |
| Still needed: photo of the receipt | තව ඕනේ: රිසිට් එකේ ෆොටෝ එක | New (28 Dec): beside the grey button |
| Change / Add name | වෙනස් කරන්න / නම දාන්න | New (28 Dec) |
| Which delivery arrived? / How many litres arrived? | ආවේ කුමන ඩිලිවරි එකද? / ලීටර් කීයක් ආවද? | New (28 Dec) |
| 400 L more than the delivery note. Check the litres. | ඩිලිවරි නෝට් එකට වඩා 400 L වැඩියි. ලීටර් ගණන බලන්න. | New (29 Dec) |
| 60 L more than was sent. Check the litres. | එව්ව ගාණට වඩා 60 L වැඩියි. ලීටර් ගණන බලන්න. | New (29 Dec) |
| More from the receipt | රිසිට් එකේ අනිත් විස්තර | New (28 Dec) |

## Things that stay in English on purpose

- Printed slips and the slip preview on the saved screen (the thermal printer has no Sinhala font; the office reads English).
- Plate numbers, store codes, slip numbers, names, station names and fuel types, which come from the server.
- Messages the server sends back on a refused setup code or slip (these come from the server and are in English).
- The admin app.
