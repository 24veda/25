import unittest
import gs_core, gs_sos

class NoLiveSender:
    mode = 'dry-run'
    def send(self, *args):
        raise AssertionError('dry-run sender must never be used for emergency dispatch')

class LiveSender:
    mode = 'live'
    def __init__(self, ok=True): self.ok=ok; self.calls=[]
    def send(self, channel, phone, body):
        self.calls.append((channel,phone,body))
        return {'ok':self.ok, 'status':201 if self.ok else 500}

class SosTests(unittest.TestCase):
    def setUp(self):
        self.con=gs_core.connect(':memory:'); gs_sos.init(self.con)
        self.payload={'name':'Test Resident','contact':'+919876543210','location':'Test Village, Main Road','category':'Flooding / rising water','details':'Water is entering the street.'}
    def tearDown(self): self.con.close()
    def test_records_without_claiming_dispatch_when_dry_run(self):
        r=gs_sos.submit(self.con,self.payload,NoLiveSender())
        self.assertEqual(r['dispatch_status'],'recorded_no_live_dispatch')
        self.assertEqual(r['provider_accepted'],0)
    def test_live_sender_provider_acceptance_is_not_delivery_claim(self):
        self.con.execute("INSERT INTO gs_recipients(name,channel,phone,consent_at,active) VALUES(?,?,?,?,1)",('Responder','sms','+919876543211','2026-01-01T00:00:00Z'))
        sender=LiveSender(); r=gs_sos.submit(self.con,self.payload,sender)
        self.assertEqual(r['dispatch_status'],'provider_accepted'); self.assertEqual(len(sender.calls),1)
        self.assertIn('does not confirm delivery',r['message'])
    def test_invalid_contact_rejected(self):
        self.payload['contact']='12345'
        with self.assertRaises(ValueError): gs_sos.submit(self.con,self.payload,NoLiveSender())
    def test_acknowledgement(self):
        r=gs_sos.submit(self.con,self.payload,NoLiveSender())
        ack=gs_sos.acknowledge(self.con,r['sos_id'],'Responder A')
        self.assertEqual(ack['ack_by'],'Responder A')
        self.assertTrue(gs_sos.acknowledge(self.con,r['sos_id'],'Responder A')['already_acknowledged'])

if __name__=='__main__': unittest.main()
