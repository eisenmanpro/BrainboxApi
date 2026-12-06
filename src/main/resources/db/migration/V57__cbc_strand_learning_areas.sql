-- V57: complete the CBC learning-area strand catalogue so paper-exam subjects
-- auto-map without a coordinator hand-typing every strand. The rows are authored
-- learning-area summaries (not an ingested KICD document) and are safe to add:
-- existing strand codes and the five curriculum-seeded subjects are untouched.

INSERT INTO cbc_strands (id, code, name, descriptor, grade_level, subject, sort_order, level) VALUES
('33333333-3333-4333-8333-333333330001', 'AGR-CROP',   'Crop Production',              'Grow, manage and harvest crops sustainably.', 'ALL', 'Agriculture', 101, 'STRAND'),
('33333333-3333-4333-8333-333333330002', 'AGR-ANIMAL', 'Animal Production',            'Keep, feed and care for farm animals.', 'ALL', 'Agriculture', 102, 'STRAND'),
('33333333-3333-4333-8333-333333330003', 'AGR-SOIL',   'Soil and Water Conservation',  'Conserve soil, water and the farm environment.', 'ALL', 'Agriculture', 103, 'STRAND'),
('33333333-3333-4333-8333-333333330004', 'AGR-BIZ',    'Agribusiness',                 'Market, cost and add value to farm products.', 'ALL', 'Agriculture', 104, 'STRAND'),

('33333333-3333-4333-8333-333333330005', 'HSC-FOOD',   'Food and Nutrition',           'Plan, prepare and serve safe, balanced meals.', 'ALL', 'Home Science', 105, 'STRAND'),
('33333333-3333-4333-8333-333333330006', 'HSC-CLOTH',  'Clothing and Textiles',        'Choose, make, repair and care for clothing.', 'ALL', 'Home Science', 106, 'STRAND'),
('33333333-3333-4333-8333-333333330007', 'HSC-HOME',   'Home Care',                    'Keep a healthy, safe and well-organised home.', 'ALL', 'Home Science', 107, 'STRAND'),
('33333333-3333-4333-8333-333333330008', 'HSC-CONSUMER','Consumer Education',          'Make informed choices about goods, money and services.', 'ALL', 'Home Science', 108, 'STRAND'),

('33333333-3333-4333-8333-333333330009', 'CAS-PERF',   'Performing Arts',              'Create and perform drama, dance and music.', 'ALL', 'Creative Arts and Sports', 109, 'STRAND'),
('33333333-3333-4333-8333-333333330010', 'CAS-VISUAL', 'Visual Arts',                  'Create and respond to drawing, painting and design.', 'ALL', 'Creative Arts and Sports', 110, 'STRAND'),
('33333333-3333-4333-8333-333333330011', 'CAS-CRAFT',  'Craft',                        'Design and make functional craft objects.', 'ALL', 'Creative Arts and Sports', 111, 'STRAND'),
('33333333-3333-4333-8333-333333330012', 'CAS-MUSIC',  'Music',                        'Listen to, create and perform music.', 'ALL', 'Creative Arts and Sports', 112, 'STRAND'),

('33333333-3333-4333-8333-333333330013', 'PHE-FIT',    'Physical Fitness',             'Develop and maintain health-related fitness.', 'ALL', 'Physical and Health Education', 113, 'STRAND'),
('33333333-3333-4333-8333-333333330014', 'PHE-SPORT',  'Sports and Games',             'Play, officiate and apply rules in sports and games.', 'ALL', 'Physical and Health Education', 114, 'STRAND'),
('33333333-3333-4333-8333-333333330015', 'PHE-HEALTH', 'Health and Hygiene',           'Apply personal and community health practices.', 'ALL', 'Physical and Health Education', 115, 'STRAND'),
('33333333-3333-4333-8333-333333330016', 'PHE-SAFETY', 'Safety and First Aid',         'Prevent injury and respond safely in emergencies.', 'ALL', 'Physical and Health Education', 116, 'STRAND'),

('33333333-3333-4333-8333-333333330017', 'BUS-ENV',    'Business Environment',         'Understand markets, business types and regulation.', 'ALL', 'Business Studies', 117, 'STRAND'),
('33333333-3333-4333-8333-333333330018', 'BUS-ENTRE',  'Entrepreneurship',             'Identify opportunities and start a small venture.', 'ALL', 'Business Studies', 118, 'STRAND'),
('33333333-3333-4333-8333-333333330019', 'BUS-FIN',    'Financial Literacy',           'Budget, save, borrow and manage money responsibly.', 'ALL', 'Business Studies', 119, 'STRAND'),
('33333333-3333-4333-8333-333333330020', 'BUS-ECON',   'Economic Concepts',            'Use supply, demand and scarcity to explain choices.', 'ALL', 'Business Studies', 120, 'STRAND'),

('33333333-3333-4333-8333-333333330021', 'PRE-DRAW',   'Technical Drawing',            'Read and produce simple technical drawings.', 'ALL', 'Pre-Technical Studies', 121, 'STRAND'),
('33333333-3333-4333-8333-333333330022', 'PRE-MAT',    'Materials and Tools',          'Select and use materials, tools and machines safely.', 'ALL', 'Pre-Technical Studies', 122, 'STRAND'),
('33333333-3333-4333-8333-333333330023', 'PRE-SAFE',   'Workshop Safety',              'Follow workshop rules and manage risks.', 'ALL', 'Pre-Technical Studies', 123, 'STRAND'),
('33333333-3333-4333-8333-333333330024', 'PRE-PROJ',   'Project Work',                 'Plan, make and evaluate a practical project.', 'ALL', 'Pre-Technical Studies', 124, 'STRAND'),

('33333333-3333-4333-8333-333333330025', 'RE-KNOW',    'Religious Knowledge',          'Understand the beliefs and teachings of a religion.', 'ALL', 'Religious Education', 125, 'STRAND'),
('33333333-3333-4333-8333-333333330026', 'RE-VALUES',  'Values and Ethics',            'Apply shared values and ethical reasoning.', 'ALL', 'Religious Education', 126, 'STRAND'),
('33333333-3333-4333-8333-333333330027', 'RE-PRACT',   'Practices and Festivals',      'Explain religious practices, symbols and festivals.', 'ALL', 'Religious Education', 127, 'STRAND'),
('33333333-3333-4333-8333-333333330028', 'RE-COMM',    'Community Living',             'Live responsibly with others in the community.', 'ALL', 'Religious Education', 128, 'STRAND'),

('33333333-3333-4333-8333-333333330029', 'ENV-ENV',    'Environment',                  'Explore and care for the local environment.', 'ALL', 'Environmental Activities', 129, 'STRAND'),
('33333333-3333-4333-8333-333333330030', 'ENV-HYG',    'Hygiene',                      'Practise personal and household hygiene.', 'ALL', 'Environmental Activities', 130, 'STRAND'),
('33333333-3333-4333-8333-333333330031', 'ENV-NUT',    'Nutrition',                    'Choose and prepare healthy food.', 'ALL', 'Environmental Activities', 131, 'STRAND'),
('33333333-3333-4333-8333-333333330032', 'ENV-SAFE',   'Safety',                       'Recognise and avoid common hazards.', 'ALL', 'Environmental Activities', 132, 'STRAND'),

('33333333-3333-4333-8333-333333330033', 'HYG-PERS',   'Personal Hygiene',             'Keep the body, clothes and surroundings clean.', 'ALL', 'Hygiene and Nutrition', 133, 'STRAND'),
('33333333-3333-4333-8333-333333330034', 'HYG-NUT',    'Nutrition',                    'Plan balanced meals for growth and health.', 'ALL', 'Hygiene and Nutrition', 134, 'STRAND'),
('33333333-3333-4333-8333-333333330035', 'HYG-HEALTH', 'Health Practices',             'Prevent illness and respond to common conditions.', 'ALL', 'Hygiene and Nutrition', 135, 'STRAND'),
('33333333-3333-4333-8333-333333330036', 'HYG-SAFE',   'Safety',                       'Stay safe at home, school and in the community.', 'ALL', 'Hygiene and Nutrition', 136, 'STRAND'),

('33333333-3333-4333-8333-333333330037', 'HED-PROM',   'Health Promotion',             'Promote physical, mental and social wellbeing.', 'ALL', 'Health Education', 137, 'STRAND'),
('33333333-3333-4333-8333-333333330038', 'HED-DISEASE','Disease Prevention',           'Understand transmission and prevention of disease.', 'ALL', 'Health Education', 138, 'STRAND'),
('33333333-3333-4333-8333-333333330039', 'HED-NUT',    'Nutrition and Fitness',        'Link food, activity and health outcomes.', 'ALL', 'Health Education', 139, 'STRAND'),
('33333333-3333-4333-8333-333333330040', 'HED-SAFE',   'Safety and First Aid',         'Prevent injury and give basic first aid.', 'ALL', 'Health Education', 140, 'STRAND'),

('33333333-3333-4333-8333-333333330041', 'CSC-SYS',    'Computer Systems',             'Identify hardware, software and networks.', 'ALL', 'Computer Science', 141, 'STRAND'),
('33333333-3333-4333-8333-333333330042', 'CSC-PROG',   'Programming',                  'Design, write and debug simple programs.', 'ALL', 'Computer Science', 142, 'STRAND'),
('33333333-3333-4333-8333-333333330043', 'CSC-DATA',   'Data and Information',         'Collect, organise and interpret digital data.', 'ALL', 'Computer Science', 143, 'STRAND'),
('33333333-3333-4333-8333-333333330044', 'CSC-CIT',    'Digital Citizenship',          'Use technology safely, legally and responsibly.', 'ALL', 'Computer Science', 144, 'STRAND'),

('33333333-3333-4333-8333-333333330045', 'PHY-MECH',   'Mechanics',                    'Explain motion, force and energy.', 'ALL', 'Physics', 145, 'STRAND'),
('33333333-3333-4333-8333-333333330046', 'PHY-ELEC',   'Electricity and Magnetism',    'Explain circuits, current and magnetic effects.', 'ALL', 'Physics', 146, 'STRAND'),
('33333333-3333-4333-8333-333333330047', 'PHY-WAVE',   'Waves and Optics',             'Explain sound, light and wave behaviour.', 'ALL', 'Physics', 147, 'STRAND'),
('33333333-3333-4333-8333-333333330048', 'PHY-THERM',  'Thermal Physics',              'Explain heat, temperature and energy transfer.', 'ALL', 'Physics', 148, 'STRAND'),

('33333333-3333-4333-8333-333333330049', 'CHEM-MATTER','Matter and Structure',         'Describe atoms, elements and compounds.', 'ALL', 'Chemistry', 149, 'STRAND'),
('33333333-3333-4333-8333-333333330050', 'CHEM-REACT', 'Chemical Reactions',           'Explain reaction types and equations.', 'ALL', 'Chemistry', 150, 'STRAND'),
('33333333-3333-4333-8333-333333330051', 'CHEM-ORG',   'Organic Chemistry',            'Describe carbon compounds and their uses.', 'ALL', 'Chemistry', 151, 'STRAND'),
('33333333-3333-4333-8333-333333330052', 'CHEM-ENV',   'Environmental Chemistry',      'Explain chemistry in soil, water and air.', 'ALL', 'Chemistry', 152, 'STRAND'),

('33333333-3333-4333-8333-333333330053', 'BIO-CELL',   'Cell Biology',                 'Describe cell structure, division and function.', 'ALL', 'Biology', 153, 'STRAND'),
('33333333-3333-4333-8333-333333330054', 'BIO-HUMAN',  'Human Biology',                'Explain human body systems and health.', 'ALL', 'Biology', 154, 'STRAND'),
('33333333-3333-4333-8333-333333330055', 'BIO-PLANT',  'Plant Biology',                'Explain plant structure, growth and reproduction.', 'ALL', 'Biology', 155, 'STRAND'),
('33333333-3333-4333-8333-333333330056', 'BIO-ECO',    'Ecology',                      'Explain interactions between organisms and environment.', 'ALL', 'Biology', 156, 'STRAND'),

('33333333-3333-4333-8333-333333330057', 'HIS-KE',     'Kenyan History',               'Explain key events and people in Kenyan history.', 'ALL', 'History', 157, 'STRAND'),
('33333333-3333-4333-8333-333333330058', 'HIS-AFR',    'African History',              'Explain major developments in African history.', 'ALL', 'History', 158, 'STRAND'),
('33333333-3333-4333-8333-333333330059', 'HIS-WORLD',  'World History',                'Explain global developments and their effects.', 'ALL', 'History', 159, 'STRAND'),
('33333333-3333-4333-8333-333333330060', 'HIS-SKILL',  'Historical Skills',            'Use evidence, chronology and source criticism.', 'ALL', 'History', 160, 'STRAND'),

('33333333-3333-4333-8333-333333330061', 'GEO-PHYS',   'Physical Geography',           'Explain landforms, climate and natural processes.', 'ALL', 'Geography', 161, 'STRAND'),
('33333333-3333-4333-8333-333333330062', 'GEO-HUMAN',  'Human Geography',              'Explain population, settlement and economic activity.', 'ALL', 'Geography', 162, 'STRAND'),
('33333333-3333-4333-8333-333333330063', 'GEO-MAP',    'Map Work',                     'Read, interpret and draw maps and graphs.', 'ALL', 'Geography', 163, 'STRAND'),
('33333333-3333-4333-8333-333333330064', 'GEO-ENV',    'Environment and Conservation', 'Explain resource use and conservation.', 'ALL', 'Geography', 164, 'STRAND');
