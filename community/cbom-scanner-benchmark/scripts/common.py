"""Shared by score.py and selftest.py: name table, matching rules, loading of list/ and normalised/."""
import csv,json,re,os,collections
HERE=os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CB=['backend','rebom-backend','rearm-cli']
TOOLS=['cdxgen13120','cdxgen13110','depscan700','cbomkit300b3','cryptoscan150','oqs221','pqaudit060','qrp0620']
FILTERED={t+'-filter':t for t in ('cdxgen13120','cdxgen13110','depscan700')}  # named configs: the CycloneDX output passed through golem-identifiers.jq
CDXONLY={t+'-cdxfile':t for t in ('cryptoscan150','oqs221','qrp0620')}  # sensitivity: the tool's CycloneDX file instead of its own report
SHOW={'cdxgen13120':'cdxgen 13.12.0','cdxgen13110':'cdxgen 13.11.0','depscan700':'dep-scan 7.0.0','cbomkit300b3':'CBOMkit 3.0.0-beta.3','cryptoscan150':'CryptoScan 1.5.0','oqs221':'oqs-scanner 2.2.1','pqaudit060':'pqaudit 0.6.0','qrp0620':'qrp-mcp 0.62.0'}
SHOW.update({k:SHOW[v]+' + Go filter' for k,v in FILTERED.items()}); SHOW.update({k:SHOW[v]+' (CycloneDX file)' for k,v in CDXONLY.items()})
MATCHED='cryptoscan150-matched'; SHOW[MATCHED]='CryptoScan 1.5.0, name read from its matched text'
QRP=re.compile(r'EC(DSA|DH)|Ed25519|JWT-[ERP]|X25519|X509|MLKEM|PGP|SSH|RSA|^(MD5|MD4|SHA-1|DES|HMAC-MD5|CSPRNG)$')  # uses inside what qrp-mcp says it reports: public-key, broken algorithms, random numbers
# ---- one name table for all tools: name as reported (upper case, no blanks) -> (normal name, class)
X='exact';F='family';N='none'
T={}
def add(cls,norm,*names):
    for n in (norm,)+names: T[n.upper().replace(' ','')]=(norm,cls)
for n,a in [('SHA-1',['SHA1']),('SHA-224',[]),('SHA-256',['SHA256']),('SHA-384',['SHA384']),('SHA-512',['SHA512']),
  ('SHA3-256',[]),('SHA3-384',[]),('SHA3-512',[]),('BLAKE3',[]),('MD5',[]),('HMAC-SHA1',[]),('HMAC-SHA256',['HMAC-SHA-256']),
  ('HMAC-SHA384',[]),('HMAC-SHA512',[]),('HKDF-SHA256',['hkdfWithSha256']),('AES-256-GCM',[]),('Ed25519',[]),('Ed448',[]),('X25519',[]),
  ('ECDSA-P224',[]),('ECDSA-P256',['ECDSA-P-256']),('ECDSA-P384',['ECDSA-P-384']),('ECDSA-P521',['ECDSA-P-521']),('ECDSA-secp256k1',[]),
  ('RSA-PKCS1v15-SHA1',['SHA1-RSA']),('RSA-PKCS1v15-SHA256',['SHA256-RSA']),('RSA-2048',[]),('RSA-3072',[]),('CSPRNG',['PRNG']),
  ('TLS',['Mutual TLS (mTLS)']),('X509-CERT',[]),('3DES',[]),('Blowfish',[]),('bcrypt',[]),('XMSS',[]),('PGP',[]),('SHAKE256',[])]: add(X,n,*a)
for n,a in [('SHA-2',[]),('SHA-384/512',[]),('SHA-3',[]),('BLAKE2',['BLAKE2b']),('HMAC-SHA2',[]),('HMAC',['HMAC Secret Pattern']),('HKDF',[]),
  ('PBKDF2',['Weak PBKDF Usage']),('Argon2',[]),('AES',[]),('AES-128',[]),('AES-256',[]),('SEED',['SEED-128']),('GMAC',[]),('CMAC',[]),('CBC-MAC',[]),
  ('RSA',[]),('ECC',['EC']),('ECC-P256',['EC-P-256']),('ECC-P384',['EC-P-384']),('ECC-P521',['EC-P-521']),('ECC-secp256k1',[]),('ECDSA',[]),('ECDSA-SHA256',[]),('ECDSA-SHA384',[]),
  ('ECDH',['ECDHE']),('DH',[]),('EdDSA',[]),('LMS/XMSS',[]),('HSS/LMS',[]),('SLH-DSA',[]),('ML-KEM',[]),('SSH',[]),
  ('X509',['X.509 certificate','Certificate Expiration Check','Certificate Subject/Issuer','Certificate Chain','Subject Alternative Name','Certificate Signature Algorithm',
   'Certificate Key Usage','X.509 Certificate Parsing','Certificate Pinning','Certificate Revocation Check','Weak Certificate Signature (SHA-1)','Self-Signed Certificate','PKCS#12 Certificate Container'])]: add(F,n,*a)
for a in ['Private Key Header','JSON Web Key (JWK)','Hardcoded Key Size','AWS KMS Key Reference','Crypto Library Dependency','RSA, ECC, AES, ML-KEM, ML-DSA','RSA/ECDSA/DH',
  'Ed25519/Curve25519 (mixed)','JWT-unverified','public-key','private-key','key','secret-key','shared-secret','token','Embedded private key material','library dependency']: T[a.upper().replace(' ','')]=('NO-ALGORITHM',N)
for n,a in [('SHA3-256',[]),('MD4',[]),('DES',[]),('HMAC-MD5',[]),('PBKDF2-HMAC-SHA1',[]),('PBKDF2-HMAC-SHA256',[]),('Argon2id',[]),('SCRAM-SHA-256',[]),('CONSTANT-TIME-COMPARE',[]),
  ('BLAKE2b-256',[]),('BLAKE2b-384',[]),('BLAKE2b-512',[]),('ECDH-P256',[]),('ECDH-P384',[]),('ECDH-P521',[]),('SecP256r1MLKEM768',[]),('SecP384r1MLKEM1024',[]),('X25519MLKEM768',[]),
  ('PGP',['OpenPGP signature']),('SSH-SIG',['SSH signature (SSHSIG)']),('TLS1.2',['TLS 1.2']),('TLS1.3',['TLS 1.3']),('X509-SPKI',['Public key (X.509 SubjectPublicKeyInfo)']),
  ('UNKNOWN-git-transport',['Git transport (HTTPS or SSH, by remote URL)'])]: add(X,n,*a)
for h in ('HS','RS','PS','ES'):
    for z in ('256','384','512'): add(X,f'JWT-{h}{z}')
def norm(name):
    k=name.upper().replace(' ','')
    if k not in T: k=re.sub(r'\(.*\)$','',k)
    if k not in T: k=re.sub(r'-P-(\d+)$',r'-P\1',k)
    return T[k]
# ---- compatibility report name -> list name
ALIAS={'JWT-HS256':['HMAC-SHA256'],'JWT-RS256':['RSA-PKCS1v15-SHA256'],'JWT-ES256':['ECDSA-P256'],'JWT-ES384':['ECDSA-P384'],'JWT-ES512':['ECDSA-P521'],'JWT-EdDSA':['Ed25519']}
FAM={'SHA-2':r'SHA-(224|256|384|512)$','SHA-384/512':r'SHA-(384|512)$','SHA-3':r'SHA3-','BLAKE2':r'BLAKE2','HMAC-SHA2':r'HMAC-SHA(256|384|512)$|JWT-HS','HMAC':r'HMAC-|JWT-HS',
 'HKDF':r'HKDF','PBKDF2':r'PBKDF2','Argon2':r'Argon2','AES':r'AES-','AES-128':r'AES-128','AES-256':r'AES-256','RSA':r'RSA|JWT-[RP]S','RSA-2048':r'RSA-(PKCS|PSS|OAEP)|JWT-[RP]S',
 'ECC':r'EC(DSA|DH)|JWT-ES|Ed25519|Ed448|X25519$','ECC-P256':r'EC(DSA|DH)-P256|JWT-ES256','ECC-P384':r'EC(DSA|DH)-P384|JWT-ES384','ECC-P521':r'EC(DSA|DH)-P521|JWT-ES512',
 'ECDSA':r'ECDSA|JWT-ES','ECDSA-SHA256':r'ECDSA|JWT-ES256','ECDSA-SHA384':r'ECDSA|JWT-ES384','ECDH':r'ECDH|X25519$','EdDSA':r'Ed25519|Ed448|JWT-EdDSA','ML-KEM':r'.*MLKEM|ML-KEM',
 'X509':r'X509','SSH':r'SSH-SIG|UNKNOWN-git-transport','LMS/XMSS':r'LMS|XMSS|HSS'}
def compat(n,row):
    a=row['algorithm']
    if n==a or n in (row['accept'] or '').split('|') or n in ALIAS.get(a,[]): return X
    if n in FAM and re.match(FAM[n],a): return F
    return None
def component(n,a):
    "the report names the hash inside the listed algorithm (SHA-256 at PBKDF2-HMAC-SHA256)"
    h={'SHA-1':'SHA1','SHA-256':'SHA256','SHA-384':'SHA384','SHA-512':'SHA512','SHA-2':'SHA(256|384|512)','MD5':'MD5','SHA-384/512':'SHA(384|512)'}.get(n)
    return bool(h and re.search(h,a.replace('SCRAM-SHA-256','SCRAM-SHA256')))
# ---- list
def load_list():
    L=[]
    for t in CB:
        for i,r in enumerate(csv.DictReader(open(f'{HERE}/list/{t}.tsv'),delimiter='\t',quoting=csv.QUOTE_NONE)):
            r['line']=int(r['line']); r['alts']=[int(x) for x in re.findall(r'\d+',r['alt_lines'] or '')]; r['id']=f'{t}:{i+2}'; r['accept']=r['accept'] or ''
            L.append(r)
    return L
def near(row,line,tol):
    if line==0: return False
    return any(abs(line-x)<=tol for x in [row['line']]+row['alts'])
def load_records(tools=TOOLS):
    R=[]
    for t in tools:
        for r in csv.DictReader(open(f'{HERE}/normalised/{t}.tsv'),delimiter='\t',quoting=csv.QUOTE_NONE):
            r['line']=int(r['line']); R.append(r)
    return R
# ---- scope of a report: by path and line only, never by tool
TEST=re.compile(r'(^|/)(test|tests|testdata|test_data|test-utils|fixtures|bom_samples|__tests__)/|_test\.go$|\.test\.ts$')
BUILD=re.compile(r'(^|/)(ci|\.github|docs)/|(^|/)Dockerfile\.|(^|/)(pom\.xml|go\.mod|go\.sum|package(-lock)?\.json|build\.sh)$|^pin-|\.md$')
class Scoper:
    def __init__(s,L):
        s.by=collections.defaultdict(list)
        for r in L: s.by[(r['target'],r['file'])].append(r)
    def __call__(s,cb,f,line):
        if TEST.search(f): return 'test'
        if BUILD.search(f): return 'other'
        rows=s.by.get((cb,f),[])
        if f=='Dockerfile':   # mixed file: product only next to a product row
            return 'product' if any(r['scope']=='product' and near(r,line,3) for r in rows) else 'other'
        if rows and not any(r['scope']=='product' for r in rows): return 'other'
        return 'product'
