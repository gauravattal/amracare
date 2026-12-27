# AmraCare lab bridge

Connects a lab analyser to AmraCare (DEV-096, handbook 9bl). Python 3.9 or newer, standard library only.

1. In AmraCare: **Lab & investigations**, **Analysers**, **Add an analyser** (name, model, protocol). Copy the key shown once.
2. On the lab PC: `python3 bridge.py --protocol hl7 --listen 0.0.0.0:5100 --url https://api.amracare.in --key an_...`
   (ASTM analysers: `--protocol astm`). Run it as a service so it starts with the PC.
3. In the analyser's LIS settings: host = the lab PC's address, port = 5100, protocol HL7 (MLLP) or ASTM, and turn on
   "send results automatically". Serial-only analysers need a serial-to-TCP adapter.
4. On each tube write the test's **Sample id** from the lab desk, and enter it as the sample id at the analyser.

Results that cannot be delivered (no internet) are kept in the spool folder and sent again every minute.
Test the bridge on its own: `python3 -m unittest test_bridge.py`.
